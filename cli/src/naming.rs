/// `<NN>-<name>`: NN is the 1-based share position, two digits, widening to
/// three from the 100th file on (so a share of 150 files sorts correctly).
pub fn file_name(position: usize, total: usize, display_name: Option<&str>, mime: Option<&str>) -> String {
    let width = if total >= 100 { 3 } else { 2 };
    format!("{position:0width$}-{}", base_name(display_name, mime))
}

const MAX_NAME: usize = 100;

fn base_name(display_name: Option<&str>, mime: Option<&str>) -> String {
    let sanitised = display_name.map(sanitise).filter(|s| !s.is_empty());
    let mime_ext = mime.and_then(extension_for_mime);
    let name = match sanitised {
        None => format!("file.{}", mime_ext.unwrap_or("bin")),
        Some(s) => match (split_extension(&s), mime_ext) {
            (None, Some(ext)) => format!("{s}.{ext}"),
            _ => s,
        },
    };
    cap(&name)
}

/// Every character outside `[A-Za-z0-9._-]` becomes `_`; leading dots are stripped.
fn sanitise(name: &str) -> String {
    name.chars()
        .map(|c| if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') { c } else { '_' })
        .collect::<String>()
        .trim_start_matches('.')
        .to_string()
}

/// `("stem", "ext")` when the name has a non-empty extension.
fn split_extension(name: &str) -> Option<(&str, &str)> {
    let dot = name.rfind('.')?;
    let (stem, ext) = (&name[..dot], &name[dot + 1..]);
    if stem.is_empty() || ext.is_empty() { None } else { Some((stem, ext)) }
}

/// Cap at 100 characters, keeping the extension.
fn cap(name: &str) -> String {
    if name.chars().count() <= MAX_NAME {
        return name.to_string();
    }
    match split_extension(name) {
        Some((stem, ext)) if ext.len() + 1 < MAX_NAME => {
            let keep = MAX_NAME - ext.len() - 1;
            format!("{}.{ext}", stem.chars().take(keep).collect::<String>())
        }
        _ => name.chars().take(MAX_NAME).collect(),
    }
}

/// The same table must exist in the Android app. Unknown → `None` → `bin`.
pub fn extension_for_mime(mime: &str) -> Option<&'static str> {
    Some(match mime.to_ascii_lowercase().as_str() {
        "image/jpeg" => "jpg",
        "image/png" => "png",
        "image/gif" => "gif",
        "image/webp" => "webp",
        "image/heic" => "heic",
        "image/heif" => "heif",
        "image/svg+xml" => "svg",
        "application/pdf" => "pdf",
        "text/plain" => "txt",
        "text/html" => "html",
        "text/markdown" => "md",
        "text/csv" => "csv",
        "application/json" => "json",
        "application/zip" => "zip",
        "video/mp4" => "mp4",
        "video/quicktime" => "mov",
        "video/webm" => "webm",
        "audio/mpeg" => "mp3",
        "audio/mp4" => "m4a",
        "audio/ogg" => "ogg",
        "audio/wav" | "audio/x-wav" => "wav",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" => "docx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" => "xlsx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" => "pptx",
        "application/vnd.oasis.opendocument.text" => "odt",
        "application/epub+zip" => "epub",
        _ => return None,
    })
}
