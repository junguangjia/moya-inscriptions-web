# Catalog photo intake

One tool for every intake round. The agent that organizes a batch of photos
writes one file, `manifest.json`; the Owner reviews and corrects it in the
workbench; `export` gives the corrected result to the later upload step. The
tool is the same for every batch. Only the data changes.

It needs Python 3.9 or later and nothing else. Previews are made with macOS
`sips`.

## Commands

```sh
python3 scripts/intake/intake.py validate <batch>
python3 scripts/intake/intake.py review   <batch>
python3 scripts/intake/intake.py export   <batch> --output reviewed.json
```

- `validate` checks the manifest and the files it names (existence, size and
  content hash; `--skip-hashes` leaves the content hash out). It prints every
  problem and exits non-zero when there is one.
- `review` opens the workbench at `http://127.0.0.1:54126/` (`--port` picks
  another port, `--read-only` saves nothing). Stop it with Ctrl-C.
- `export` prints the manifest with the Owner's corrections applied.

## A batch directory

```text
<batch>/
  manifest.json   written by the agent; the workbench never changes it
  state/          the Owner's corrections; written only by the workbench
  cache/          previews made from the source photos; safe to delete
  candidates/     optional compressed copies proposed for upload
```

The source photos stay where they are. `batch.sourceRoot` in the manifest names
their directory, absolute or relative to the batch directory. They are opened
read-only. Batch directories hold private photos and stay outside the
repository.

## The manifest (version 1)

`schema/manifest-v1.schema.json` describes the file; `validate` is the authority
and also checks what a schema cannot (references, parent cycles, the files on
disk).

- `photos`: one entry per source file, with `index` (unique in the batch, shown
  as `#index`), `sha256`, `path`, `bytes`, and optionally size, capture time,
  camera, `rotation` (clockwise, after the EXIF orientation), `duplicateOf`,
  `candidate` (the compressed copy), `upload` (`keep` or `skip`), and what the
  agent saw: `observation`, `visibleText`, `basis`, `open`.
- `objects`: one entry per thing photographed, with `key`, `title`, `kind`,
  `certainty`, `photos`, and optionally `parent`, `known`, `candidates`, `open`,
  `evidence`, `sources`, `links`.
- `relations`: `{from, type, to, note}` between two objects.

Vocabulary:

| Field       | Values                                                                                                                                                                          |
| ----------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `certainty` | `confirmed` 身份已确定, `probable` 大概确定, `partial` 部分信息已定, `unknown` 具体身份未定. Local review tiers; they are not uploaded.                                         |
| `scope`     | 拍摄范围 of a photo within an object: `environment` 环境, `whole` 整体, `detail` 局部, `label` 展签或说明牌, `other` 其他. Optional.                                            |
| `parts`     | 物件部位 of a photo within an object: free tags such as 碑阳, 碑阴, 碑额, 志盖, 卷首, 题跋, 印章. Optional.                                                                     |
| `type`      | `same-text-different-carrier` 同文异载体, `rubbing-of` 拓本, `copy-of` 摹刻或翻刻, `part-of-same-work` 同一件的不同部分, `same-site` 同处, `related` 相关 (say what in `note`). |

A photo may belong to several objects (a site view and a stele in it). A photo
that no object names waits in the workbench's 待归组 tray.

## Labelling guide

Every intake agent labels by these rules, so that rounds stay comparable. They
come from the 2026-11 round, whose labels the Owner accepted after an
image-checked audit.

拍摄范围 (`scope`) is judged relative to the object the photo is filed under:

- `environment`: the setting. The approach, landscape, buildings, a hall or cave
  as a space, a wide view in which individual works are small or absent.
- `whole`: the object, or the face being documented (the whole 碑阳, the whole
  scroll, the whole rubbing), in full or nearly in full. For a site, its full
  panorama.
- `detail`: one part of the object: a section, characters close up, a seal, a
  colophon, damage.
- `label`: a museum label, information board or plaque about the object.
- `other`: belongs to the object but is none of the above (a book page, a
  screen, a document).
- Leave it empty only when it cannot be told even after looking at the photo.

Site and context objects need care. A close or medium view of one niche, figure,
stele or inscription inside a site is `detail` for the site, not `environment`.
A wide view of a whole cliff or cave wall full of small inscriptions is
`environment` when the site is larger than that wall, and `whole` when the site
object is that cliff or wall itself. A photo filed under both a site and a work
in it is judged separately for each.

A work photographed with its label in frame takes the scope of the work when the
work is what the photo documents; it is `label` only when the label is the
subject.

物件部位 (`parts`) names which physical or structural part is shown:

- Use the established names when they
  fit: 碑阳, 碑阴, 碑侧, 碑额, 碑首, 碑座, 龟趺, 志盖, 志石, 卷首, 引首, 本幅, 题跋, 隔水, 诗塘, 印章, 印面, 边款, 款识, 龛, 崖面, 题刻, 洞顶, 阙身, 阙楼, 幢身.
- A face of a multi-faced object (汉文面) or a numbered physical section
  (第一札, 右页, 上横石) is a part.
- Never a content title, poem or letter name, person name or work name; those
  stay in the observation text.
- Never furniture or displays (展柜, 锦旗, 灯箱) and never a sign (that is the
  `label` scope).
- Keep one spelling per meaning (崖面, not also 崖壁 or 岩面), after checking
  that each affected use means the same thing, but do not merge different
  parts: 碑首 (the carved crown) is not 碑额 (the inscribed panel).
- Leave the list empty when no part is clear.

Relations:

- Use the most precise type the evidence supports; `related` needs a `note`
  saying what the link is.
- Put directed types the right way round: for `rubbing-of` the rubbing is
  `from`; for `copy-of` the copy is `from`.
- Sharing a name, or being mentioned in another object's text, is not enough on
  its own.
- Two records that are one physical object are not a relation: say so in both
  objects' `open` list so that the Owner merges them in the workbench.
- End the `note` of a relation the agent inferred with 「（AI 推断，待核）」.

How to label:

- Have two agents label every photo independently. Where they disagree, a third
  agent looks at the photo and decides.
- For relations, one agent types each relation and a second agent tries to
  refute it; keep only the ones it cannot refute.
- Look at the photo whenever the recorded text does not settle the question; do
  not trust keyword guesses.
- Before handing the batch over, audit a stratified random sample with an agent
  that did not label it and must look at every photo. Fix any systematic error
  across the whole batch, not only in the sample, by checking each affected
  photo again rather than replacing labels by name.
- Apply a tag rename or merge only to the objects whose examples justify it,
  never to the whole batch by name.

## What the Owner can do in the workbench

- Find objects by name, file name, date or text read from the photo; filter by
  certainty and by what is still unchecked.
- Read each photo's observation and each object's evidence and sources; compare
  two photos side by side; open the full-size photo or the compressed copy.
- Move photos to another object, split photos into a new object, merge objects,
  rename an object. Each change is previewed before it is saved.
- Set a photo's 拍摄范围 and 物件部位, one photo or many at once.
- Add or remove a relation between two objects.
- Mark an object as checked, and leave a note for the next organizing pass.

Every saved change can be undone, most recent first. Corrections are kept in
`state/` as one state file plus one receipt per change.

## The reviewed export

`export` writes the manifest's shape under the format name
`artvenn-intake-reviewed`. Each object also has a `review` entry: `reviewed`,
`adjusted`, `notes`, `mergedFrom`, and `unassigned` for the tray. An object the
Owner created has a key that starts with `user:`.

## Rules for an intake round

1. Label by the [labelling guide](#labelling-guide), produce `manifest.json` and
   make `validate` pass. Do not write another review page, spreadsheet, archive
   or one-off review script for the round.
2. A new need (a field, a filter, a kind of correction) is a change to this tool
   and its tests, made once for every later round.
3. Never edit `state/`. To take the Owner's notes into account, read `export`
   and write a new `manifest.json`; the workbench keeps the corrections and
   shows that the manifest changed.
4. A change to the vocabulary or the manifest's shape bumps `version`.

## Safety

The server binds to `127.0.0.1`, answers only requests that carry the session
cookie the page set, refuses a write from another origin, and has no upload,
publish or delete route. The tool contains no network client.

## Tests

```sh
python3 -I -B scripts/intake/tests/run_all.py
node --test scripts/intake-workbench.test.mjs
```

The tests use a synthetic batch written to a temporary directory.
