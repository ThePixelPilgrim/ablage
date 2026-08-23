# Contract fixtures

One directory per case. `input.json` describes what a producer received;
`expected/` is what it must write.

input.json
  id            fixed id (producers normally generate one)
  source        "ablage-cli" | "ablage-android"
  title, text, comment, url   string or null; `url` null means "derive from text"
  files[]       { display_name: string|null, mime: string|null, content: string }
                content is the file's bytes as UTF-8 text (fixtures never need binary)

expected/item.json      exact bytes of item.json
expected/files.txt      on-disk names under files/, one per line, share order; empty file = no files/ dir
expected/subject.txt    exact commit message
expected/invalid        present instead of the above when the producer must refuse
