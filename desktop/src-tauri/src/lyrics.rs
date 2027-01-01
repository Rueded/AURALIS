use crate::models::{LyricLine, LyricsResult, Track};
use base64::Engine;
use lofty::file::TaggedFileExt;
use lofty::probe::Probe;
use lofty::tag::ItemKey;
use std::fs;
use std::path::Path;

pub async fn fetch_lyrics_for_track(track: &Track) -> LyricsResult {
    // 1. Local sidecar .lrc file
    let audio_path = Path::new(&track.path);
    let lrc_path = audio_path.with_extension("lrc");
    if lrc_path.exists() {
        if let Ok(content) = fs::read_to_string(&lrc_path) {
            let lines = ensure_credit_header(parse_lrc(&content), track);
            if !lines.is_empty() {
                return LyricsResult {
                    track_id: track.id.clone(),
                    source: "Local .lrc".into(),
                    synced: true,
                    lines,
                };
            }
        }
    }

    // 2. Embedded lyrics tag (USLT / LYRICS)
    if let Ok(tagged) = Probe::open(audio_path).and_then(|p| p.read()) {
        if let Some(tag) = tagged.primary_tag().or_else(|| tagged.first_tag()) {
            if let Some(raw) = tag.get_string(&ItemKey::Lyrics) {
                let parsed = parse_lrc(raw);
                if !parsed.is_empty() {
                    return LyricsResult {
                        track_id: track.id.clone(),
                        source: "Embedded Tag".into(),
                        synced: true,
                        lines: ensure_credit_header(parsed, track),
                    };
                }
                let plain: Vec<LyricLine> = raw
                    .lines()
                    .map(|l| l.trim())
                    .filter(|l| !l.is_empty())
                    .map(|l| LyricLine {
                        time_ms: 0,
                        text: l.to_string(),
                        translation: None,
                    })
                    .collect();
                if !plain.is_empty() {
                    return LyricsResult {
                        track_id: track.id.clone(),
                        source: "Embedded Unsynced".into(),
                        synced: false,
                        lines: plain,
                    };
                }
            }
        }
    }

    // 3. Concurrent zero-key multi-source lookup (QQ Music + NetEase + LRCLIB)
    let (qq_res, netease_res, lrclib_res) = tokio::join!(
        fetch_qq_music(track),
        fetch_netease(track),
        fetch_lrclib(track),
    );

    let candidates: Vec<(i32, LyricsResult)> = [qq_res, netease_res, lrclib_res]
        .into_iter()
        .flatten()
        .map(|res| {
            let mut score = 0;
            if res.synced {
                score += 60;
            }
            if res.lines.iter().any(|l| l.translation.is_some()) {
                score += 25;
            }
            if res.lines.iter().take(6).any(|l| is_credit_line(&l.text)) {
                score += 18;
            }
            if res.lines.len() >= 10 {
                score += 15;
            }
            (score, res)
        })
        .collect();

    if let Some((_, mut best)) = candidates.into_iter().max_by_key(|(s, _)| *s) {
        if best.synced {
            best.lines = ensure_credit_header(best.lines, track);
        }
        return best;
    }

    LyricsResult {
        track_id: track.id.clone(),
        source: "None".into(),
        synced: false,
        lines: Vec::new(),
    }
}

fn build_http_client() -> Option<reqwest::Client> {
    reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(6))
        .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
        .build()
        .ok()
}

fn norm_match_text(s: &str) -> String {
    s.to_lowercase()
        .chars()
        .filter(|c| c.is_alphanumeric())
        .collect()
}

fn score_candidate(
    track: &Track,
    cand_title: &str,
    cand_artist: &str,
    cand_dur_secs: i64,
) -> i32 {
    let t_norm = norm_match_text(&track.title);
    let a_norm = norm_match_text(&track.artist);
    let ct = norm_match_text(cand_title);
    let ca = norm_match_text(cand_artist);

    let mut score = 0;
    if !t_norm.is_empty() && ct == t_norm {
        score += 55;
    } else if !t_norm.is_empty() && (ct.contains(&t_norm) || t_norm.contains(&ct)) {
        score += 32;
    }
    if !a_norm.is_empty() && (ca.contains(&a_norm) || a_norm.contains(&ca)) {
        score += 30;
    }
    let track_dur = (track.duration_ms / 1000) as i64;
    if track_dur > 0 && cand_dur_secs > 0 {
        let diff = (track_dur - cand_dur_secs).abs();
        if diff <= 3 {
            score += 25;
        } else if diff <= 8 {
            score += 12;
        } else if diff > 25 {
            score -= 30;
        }
    }
    score
}

/// QQ Music zero-key search + lyric (returns original + bilingual translation + full credits)
async fn fetch_qq_music(track: &Track) -> Option<LyricsResult> {
    let client = build_http_client()?;
    let keywords = format!("{} {}", track.title, track.artist);
    let resp = client
        .get("https://c.y.qq.com/soso/fcgi-bin/client_search_cp")
        .header("Referer", "https://y.qq.com/")
        .query(&[
            ("p", "1"),
            ("n", "8"),
            ("w", keywords.as_str()),
            ("format", "json"),
        ])
        .send()
        .await
        .ok()?;

    let json: serde_json::Value = resp.json().await.ok()?;
    let list = json.get("data")?.get("song")?.get("list")?.as_array()?;

    let mut best_mid: Option<String> = None;
    let mut best_score = 15;
    for song in list {
        let mid = song.get("songmid").and_then(|v| v.as_str()).unwrap_or("");
        if mid.is_empty() {
            continue;
        }
        let title = song.get("songname").and_then(|v| v.as_str()).unwrap_or("");
        let artist = song
            .get("singer")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .filter_map(|s| s.get("name").and_then(|n| n.as_str()))
                    .collect::<Vec<_>>()
                    .join(" ")
            })
            .unwrap_or_default();
        let dur = song.get("interval").and_then(|v| v.as_i64()).unwrap_or(0);
        let sc = score_candidate(track, title, &artist, dur);
        if sc > best_score {
            best_score = sc;
            best_mid = Some(mid.to_string());
        }
    }

    let songmid = best_mid?;
    let lrc_resp = client
        .get("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg")
        .header("Referer", "https://y.qq.com/")
        .query(&[
            ("songmid", songmid.as_str()),
            ("g_tk", "5381"),
            ("format", "json"),
            ("inCharset", "utf8"),
            ("outCharset", "utf-8"),
            ("notice", "0"),
            ("platform", "yqq.json"),
            ("needNewCode", "0"),
        ])
        .send()
        .await
        .ok()?;

    let lrc_json: serde_json::Value = lrc_resp.json().await.ok()?;
    let lyric_b64 = lrc_json.get("lyric").and_then(|v| v.as_str())?;
    let raw_bytes = base64::engine::general_purpose::STANDARD
        .decode(lyric_b64.trim())
        .ok()?;
    let raw_lrc = decode_html_entities(&String::from_utf8_lossy(&raw_bytes));

    let trans_lrc = lrc_json
        .get("trans")
        .and_then(|v| v.as_str())
        .filter(|s| !s.trim().is_empty())
        .and_then(|b64| base64::engine::general_purpose::STANDARD.decode(b64.trim()).ok())
        .map(|b| decode_html_entities(&String::from_utf8_lossy(&b)));

    let lines = if let Some(trans) = trans_lrc {
        merge_two_lrc_streams(&raw_lrc, &trans)
    } else {
        parse_lrc(&raw_lrc)
    };

    if lines.is_empty() {
        return None;
    }

    Some(LyricsResult {
        track_id: track.id.clone(),
        source: "QQ Music".into(),
        synced: true,
        lines,
    })
}

/// NetEase Cloud Music zero-key search + lyric (returns original + tlyric translation + credits)
async fn fetch_netease(track: &Track) -> Option<LyricsResult> {
    let client = build_http_client()?;
    let keywords = format!("{} {}", track.title, track.artist);
    let resp = client
        .get("https://music.163.com/api/search/get")
        .header("Referer", "https://music.163.com/")
        .query(&[("s", keywords.as_str()), ("type", "1"), ("limit", "8")])
        .send()
        .await
        .ok()?;

    let json: serde_json::Value = resp.json().await.ok()?;
    let songs = json.get("result")?.get("songs")?.as_array()?;

    let mut best_id: Option<u64> = None;
    let mut best_score = 15;
    for song in songs {
        let id = song.get("id").and_then(|v| v.as_u64()).unwrap_or(0);
        if id == 0 {
            continue;
        }
        let title = song.get("name").and_then(|v| v.as_str()).unwrap_or("");
        let artist = song
            .get("artists")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .filter_map(|a| a.get("name").and_then(|n| n.as_str()))
                    .collect::<Vec<_>>()
                    .join(" ")
            })
            .unwrap_or_default();
        let dur = song.get("duration").and_then(|v| v.as_i64()).unwrap_or(0) / 1000;
        let sc = score_candidate(track, title, &artist, dur);
        if sc > best_score {
            best_score = sc;
            best_id = Some(id);
        }
    }

    let song_id = best_id?;
    let lrc_resp = client
        .get("https://music.163.com/api/song/lyric")
        .header("Referer", "https://music.163.com/")
        .query(&[
            ("id", song_id.to_string().as_str()),
            ("lv", "1"),
            ("tv", "1"),
            ("kv", "1"),
        ])
        .send()
        .await
        .ok()?;

    let lrc_json: serde_json::Value = lrc_resp.json().await.ok()?;
    let raw_lrc = lrc_json.get("lrc")?.get("lyric")?.as_str()?;
    if raw_lrc.trim().is_empty() {
        return None;
    }
    let trans_lrc = lrc_json
        .get("tlyric")
        .and_then(|v| v.get("lyric"))
        .and_then(|v| v.as_str())
        .filter(|s| !s.trim().is_empty());

    let lines = if let Some(trans) = trans_lrc {
        merge_two_lrc_streams(raw_lrc, trans)
    } else {
        parse_lrc(raw_lrc)
    };

    if lines.is_empty() {
        return None;
    }

    Some(LyricsResult {
        track_id: track.id.clone(),
        source: "NetEase".into(),
        synced: true,
        lines,
    })
}

async fn fetch_lrclib(track: &Track) -> Option<LyricsResult> {
    let client = build_http_client()?;
    let dur_secs = (track.duration_ms / 1000).max(1);
    let resp = client
        .get("https://lrclib.net/api/get")
        .query(&[
            ("track_name", track.title.as_str()),
            ("artist_name", track.artist.as_str()),
            ("album_name", track.album.as_str()),
            ("duration", &dur_secs.to_string()),
        ])
        .send()
        .await
        .ok()?;

    if !resp.status().is_success() {
        let search_resp = client
            .get("https://lrclib.net/api/search")
            .query(&[("q", &format!("{} {}", track.artist, track.title))])
            .send()
            .await
            .ok()?;
        let arr: serde_json::Value = search_resp.json().await.ok()?;
        let first = arr.as_array()?.first()?;
        return parse_lrclib_object(track, first);
    }

    let obj: serde_json::Value = resp.json().await.ok()?;
    parse_lrclib_object(track, &obj)
}

fn parse_lrclib_object(track: &Track, obj: &serde_json::Value) -> Option<LyricsResult> {
    if let Some(synced) = obj.get("syncedLyrics").and_then(|v| v.as_str()) {
        let lines = parse_lrc(synced);
        if !lines.is_empty() {
            return Some(LyricsResult {
                track_id: track.id.clone(),
                source: "LRCLIB Synced".into(),
                synced: true,
                lines,
            });
        }
    }
    if let Some(plain) = obj.get("plainLyrics").and_then(|v| v.as_str()) {
        let lines: Vec<LyricLine> = plain
            .lines()
            .map(|l| l.trim())
            .filter(|l| !l.is_empty())
            .map(|l| LyricLine {
                time_ms: 0,
                text: l.to_string(),
                translation: None,
            })
            .collect();
        if !lines.is_empty() {
            return Some(LyricsResult {
                track_id: track.id.clone(),
                source: "LRCLIB Plain".into(),
                synced: false,
                lines,
            });
        }
    }
    None
}

fn decode_html_entities(s: &str) -> String {
    s.replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&quot;", "\"")
        .replace("&#34;", "\"")
        .replace("&amp;", "&")
        .replace("&#38;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}

fn is_credit_line(text: &str) -> bool {
    let t = text.trim();
    let lower = t.to_lowercase();
    let cn_prefixes = [
        "作词", "作曲", "编曲", "制作", "演唱", "歌手", "词", "曲", "混音", "母带", "录音",
        "监制", "吉他", "贝斯", "鼓", "和声", "弦乐", "钢琴", "出品", "发行", "企划",
    ];
    for p in cn_prefixes {
        if let Some(rest) = t.strip_prefix(p) {
            let trimmed = rest.trim_start();
            if trimmed.starts_with(':') || trimmed.starts_with('：') || trimmed.starts_with('/') {
                return true;
            }
        }
    }
    let en_prefixes = [
        "lyrics", "lyricist", "composer", "composed", "arranger", "arranged", "producer",
        "produced", "vocal", "singer", "artist", "mixing", "mastering",
    ];
    for p in en_prefixes {
        if let Some(rest) = lower.strip_prefix(p) {
            let trimmed = rest.trim_start();
            if trimmed.starts_with(':') || trimmed.starts_with("by ") {
                return true;
            }
        }
    }
    false
}

fn strip_word_tags(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let mut chars = raw.chars().peekable();
    while let Some(c) = chars.next() {
        if c == '<' {
            let mut look = String::new();
            let mut closed = false;
            while let Some(&nc) = chars.peek() {
                chars.next();
                if nc == '>' {
                    closed = true;
                    break;
                }
                look.push(nc);
                if look.len() > 14 {
                    break;
                }
            }
            if !(closed && parse_timestamp_tag(&look).is_some()) {
                out.push('<');
                out.push_str(&look);
                if closed {
                    out.push('>');
                }
            }
        } else {
            out.push(c);
        }
    }
    out.trim().to_string()
}

/// Parses NetEase JSON credit line: `{"t":0,"c":[{"tx":"作词: "},{"tx":"XXX"}]}`
fn parse_netease_json_line(trimmed: &str) -> Option<LyricLine> {
    if !trimmed.starts_with('{') || !trimmed.contains("\"t\":") {
        return None;
    }
    let v: serde_json::Value = serde_json::from_str(trimmed).ok()?;
    let time_ms = v.get("t")?.as_u64().unwrap_or(0);
    let arr = v.get("c")?.as_array()?;
    let mut text = String::new();
    for item in arr {
        if let Some(tx) = item.get("tx").and_then(|s| s.as_str()) {
            text.push_str(tx);
        }
    }
    let cleaned = text.trim().to_string();
    if cleaned.is_empty() {
        None
    } else {
        Some(LyricLine {
            time_ms,
            text: cleaned,
            translation: None,
        })
    }
}

/// Parses LRC with full support for:
/// - `[mm:ss.xx]` / `[mm:ss.xxx]` synced lines + inline `<mm:ss.xx>` word tags
/// - NetEase JSON credit lines (`{"t":0,"c":[...]}`)
/// - `[ti:]` / `[ar:]` / `[al:]` / `[au:]` metadata tags
/// - Preserving multiple credit lines at `00:00.00` without overwriting them into translations!
pub fn parse_lrc(raw: &str) -> Vec<LyricLine> {
    let mut entries: Vec<LyricLine> = Vec::new();
    let mut meta_artist: Option<String> = None;
    let mut meta_author: Option<String> = None;

    for line in raw.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        if let Some(jl) = parse_netease_json_line(trimmed) {
            entries.push(jl);
            continue;
        }
        if !trimmed.starts_with('[') {
            continue;
        }

        // Capture metadata tags like [ar:...] [au:...]
        if let Some(end) = trimmed.find(']') {
            let tag = &trimmed[1..end];
            if let Some((k, v)) = tag.split_once(':') {
                let kl = k.trim().to_lowercase();
                let val = v.trim();
                if !val.is_empty() && parse_timestamp_tag(tag).is_none() {
                    if kl == "ar" && meta_artist.is_none() {
                        meta_artist = Some(val.to_string());
                    } else if (kl == "au" || kl == "by") && meta_author.is_none() {
                        meta_author = Some(val.to_string());
                    }
                }
            }
        }

        let mut rest = trimmed;
        let mut timestamps: Vec<u64> = Vec::new();
        while rest.starts_with('[') {
            if let Some(end) = rest.find(']') {
                let tag = &rest[1..end];
                if let Some(ms) = parse_timestamp_tag(tag) {
                    timestamps.push(ms);
                }
                rest = &rest[end + 1..];
            } else {
                break;
            }
        }
        let text = strip_word_tags(rest);
        if timestamps.is_empty() || text.is_empty() {
            continue;
        }
        for ts in timestamps {
            entries.push(LyricLine {
                time_ms: ts,
                text: text.clone(),
                translation: None,
            });
        }
    }

    entries.sort_by_key(|l| l.time_ms);

    // Smart bilingual merge (exact port of mobile LrcParser.canPairBilingual):
    // NEVER collapse two credit lines (e.g. 作词 / 作曲 / 编曲 at 00:00.00) into a single translation!
    let mut merged: Vec<LyricLine> = Vec::with_capacity(entries.len());
    for line in entries {
        if let Some(prev) = merged.last_mut() {
            let same_ts = line.time_ms.abs_diff(prev.time_ms) <= 50;
            let both_non_credit = !is_credit_line(&prev.text) && !is_credit_line(&line.text);
            if same_ts && both_non_credit && prev.translation.is_none() && prev.text != line.text {
                prev.translation = Some(line.text);
                continue;
            }
            if same_ts && prev.text == line.text {
                continue;
            }
        }
        merged.push(line);
    }

    // If LRC had [ar:] / [au:] tags and no credit lines at start, prepend them cleanly at 0ms
    let has_credits = merged.iter().take(6).any(|l| is_credit_line(&l.text));
    if !has_credits && !merged.is_empty() {
        let mut prefix = Vec::new();
        if let Some(ar) = meta_artist {
            prefix.push(LyricLine {
                time_ms: 0,
                text: format!("演唱 : {ar}"),
                translation: None,
            });
        }
        if let Some(au) = meta_author {
            prefix.push(LyricLine {
                time_ms: 0,
                text: format!("作词/编曲 : {au}"),
                translation: None,
            });
        }
        if !prefix.is_empty() {
            prefix.extend(merged);
            return prefix;
        }
    }

    merged
}

/// Merges a separate original LRC and translation LRC (used by QQ Music & NetEase tlyric).
fn merge_two_lrc_streams(orig_raw: &str, trans_raw: &str) -> Vec<LyricLine> {
    let mut orig = parse_lrc(orig_raw);
    let trans = parse_lrc(trans_raw);
    if trans.is_empty() {
        return orig;
    }
    for line in &mut orig {
        if line.translation.is_some() || is_credit_line(&line.text) {
            continue;
        }
        if let Some(t) = trans
            .iter()
            .find(|tl| !is_credit_line(&tl.text) && tl.time_ms.abs_diff(line.time_ms) <= 120)
        {
            if t.text != line.text && t.text != "//" {
                line.translation = Some(t.text.clone());
            }
        }
    }
    orig
}

/// Ensures lyrics start with at least singer/song info when external LRC omitted credits completely.
fn ensure_credit_header(mut lines: Vec<LyricLine>, track: &Track) -> Vec<LyricLine> {
    if lines.is_empty() {
        return lines;
    }
    let has_credit = lines.iter().take(6).any(|l| is_credit_line(&l.text));
    if !has_credit && !track.artist.trim().is_empty() {
        let first_ts = lines.first().map(|l| l.time_ms).unwrap_or(0);
        if first_ts >= 1500 {
            lines.insert(
                0,
                LyricLine {
                    time_ms: 0,
                    text: format!("演唱 : {}", track.artist.trim()),
                    translation: None,
                },
            );
        }
    }
    lines
}

fn parse_timestamp_tag(tag: &str) -> Option<u64> {
    let (mm, sec_part) = tag.split_once(':')?;
    let mins: u64 = mm.trim().parse().ok()?;
    let (ss, frac) = match sec_part.split_once('.').or_else(|| sec_part.split_once(':')) {
        Some((s, f)) => (s, f),
        None => (sec_part, "0"),
    };
    let secs: u64 = ss.trim().parse().ok()?;
    let frac_trimmed = frac.trim();
    let ms: u64 = match frac_trimmed.len() {
        0 => 0,
        1 => frac_trimmed.parse::<u64>().ok()? * 100,
        2 => frac_trimmed.parse::<u64>().ok()? * 10,
        _ => frac_trimmed[..3].parse::<u64>().ok()?,
    };
    Some(mins * 60_000 + secs * 1000 + ms)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_bilingual_and_preserves_multiple_credits() {
        let sample = "{\"t\":0,\"c\":[{\"tx\":\"作词: \"},{\"tx\":\"方文山\"}]}\n[00:00.00]作曲 : 周杰伦\n[00:00.00]编曲 : 林迈可\n[00:12.50]Hello world\n[00:12.50]你好世界";
        let lines = parse_lrc(sample);
        assert_eq!(lines.len(), 4);
        assert_eq!(lines[0].text, "作词: 方文山");
        assert_eq!(lines[1].text, "作曲 : 周杰伦");
        assert_eq!(lines[2].text, "编曲 : 林迈可");
        assert_eq!(lines[3].text, "Hello world");
        assert_eq!(lines[3].translation.as_deref(), Some("你好世界"));
    }
}
