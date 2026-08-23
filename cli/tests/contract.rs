use ablage::item::{Item, ItemId};
use ablage::naming::file_name;
use serde::Deserialize;
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Deserialize)]
struct Input {
    id: String,
    source: String,
    title: Option<String>,
    text: Option<String>,
    comment: Option<String>,
    url: Option<String>,
    files: Vec<InputFile>,
}

#[derive(Deserialize)]
struct InputFile {
    display_name: Option<String>,
    mime: Option<String>,
    #[allow(dead_code)]
    content: String,
}

fn fixtures() -> Vec<PathBuf> {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures");
    let mut dirs: Vec<PathBuf> = fs::read_dir(&root)
        .unwrap()
        .map(|e| e.unwrap().path())
        .filter(|p| p.is_dir())
        .collect();
    dirs.sort();
    assert!(dirs.len() >= 8, "expected the fixture cases, found {}", dirs.len());
    dirs
}

#[test]
fn every_fixture_reproduces_item_json_names_and_subject() {
    for case in fixtures() {
        let name = case.file_name().unwrap().to_string_lossy().to_string();
        let input: Input =
            serde_json::from_str(&fs::read_to_string(case.join("input.json")).unwrap()).unwrap();
        let id = ItemId::parse(&input.id).unwrap();
        let item = Item::new(id, input.source, input.title, input.url, input.text, input.comment);

        let names: Vec<String> = input
            .files
            .iter()
            .enumerate()
            .map(|(i, f)| file_name(i + 1, input.files.len(), f.display_name.as_deref(), f.mime.as_deref()))
            .collect();

        if case.join("expected/invalid").exists() {
            assert!(!item.is_valid(!names.is_empty()), "{name}: must be invalid");
            continue;
        }
        assert!(item.is_valid(!names.is_empty()), "{name}: must be valid");

        let expected_json = fs::read_to_string(case.join("expected/item.json")).unwrap();
        assert_eq!(item.to_json(), expected_json, "{name}: item.json");

        let expected_names: Vec<String> = fs::read_to_string(case.join("expected/files.txt"))
            .unwrap()
            .lines()
            .map(str::to_string)
            .collect();
        assert_eq!(names, expected_names, "{name}: file names");

        let expected_subject = fs::read_to_string(case.join("expected/subject.txt")).unwrap();
        assert_eq!(
            item.commit_subject(names.first().map(String::as_str)),
            expected_subject.trim_end_matches('\n'),
            "{name}: commit subject"
        );

        // Round trip: parsing our own output yields the same bytes again.
        assert_eq!(Item::from_json(&item.to_json()).unwrap().to_json(), expected_json);
    }
}

#[test]
fn id_generation_and_parsing() {
    use chrono::{TimeZone, Utc};
    let now = Utc.with_ymd_and_hms(2026, 8, 21, 14, 15, 3).unwrap();
    let id = ItemId::generate(now);
    let s = id.as_str();
    assert_eq!(&s[..16], "20260821T141503Z");
    assert_eq!(s.len(), 21);
    assert!(s[17..].chars().all(|c| c.is_ascii_hexdigit() && !c.is_ascii_uppercase()));
    let parsed = ItemId::parse(s).unwrap();
    assert_eq!(parsed.created_at(), now);
    assert_eq!(parsed.relative_dir(), std::path::PathBuf::from(format!("items/2026/08/{s}")));
    assert!(ItemId::parse("2026-08-21-nope").is_err());
    assert!(ItemId::parse("20260821T141503Z-7F3A").is_err(), "uppercase hex is rejected");
}
