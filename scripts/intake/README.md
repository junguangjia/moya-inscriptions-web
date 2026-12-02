# Catalog photo intake

One tool for every intake round. The agent that organizes a batch of photos
writes one file, `manifest.json`; the Owner reviews and corrects it in the
workbench; `export` gives the corrected result, and `upload` takes it into the
Catalog. The tool is the same for every batch. Only the data changes.

It needs Python 3.9 or later and nothing else. Previews and upload copies are
made with macOS `sips`.

## Commands

```sh
python3 scripts/intake/intake.py validate <batch>
python3 scripts/intake/intake.py review   <batch>
python3 scripts/intake/intake.py export   <batch> --output reviewed.json
python3 scripts/intake/intake.py upload   <batch> [--objects K,K | --sample N] [--execute]
```

- `validate` checks the manifest and the files it names (existence, size and
  content hash; `--skip-hashes` leaves the content hash out). It prints every
  problem and exits non-zero when there is one.
- `review` opens the workbench at `http://127.0.0.1:54126/` (`--port` picks
  another port, `--read-only` saves nothing). Stop it with Ctrl-C.
- `export` prints the manifest with the Owner's corrections applied.
- `upload` takes the export into the Catalog through Admin MCP; see
  [Upload](#upload). Without `--execute` it writes nothing outside the batch
  directory.

## A batch directory

```text
<batch>/
  manifest.json   written by the agent; the workbench never changes it
  state/          the Owner's corrections; written only by the workbench
  cache/          previews made from the source photos; safe to delete
  candidates/     optional compressed copies proposed for upload
  upload/         plan.json, journal-<target>.jsonl and copies/, written by `upload`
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

## Upload

`upload` is step D of #429 under the 2026-12-02 Catalog intake upload amendment
(`docs/governance/amendments/2026-12-02-catalog-intake-upload.md`). It reads
only the reviewed export: what `export` prints from `manifest.json` and
`state/`, or a file `export --output` wrote (`--reviewed FILE`). Every object
becomes a private `object` draft with its images, 拍摄范围, 物件部位 and 依据;
each `parent` becomes a `part-of` relation and each typed relation is written
with its direction. It never publishes, approves or prepares delivery, and it
never changes a record it finds already there.

```sh
# 1. Dry-run: nothing leaves this machine. Pins the plan in <batch>/upload/plan.json.
python3 scripts/intake/intake.py upload <batch> --objects SITE,STELE-A
# 2. The same selection, written to the local Development Admin (the key file is chmod 600).
python3 scripts/intake/intake.py upload <batch> --objects SITE,STELE-A --execute --key-file <key-file>
# 3. Interrupted, or waiting for the Owner: run step 2 again.
```

- Selection: all objects, `--objects K,K` or `--sample N` (the same N every
  time). A sub-object brings the wholes it is part of; a typed relation to an
  object outside the run waits for a run that holds both.
- Dry-run prints the counts (records, images, shared images, HEIC and turned
  photos, `part-of` and typed relations, 依据 lines, 内部备注 overflow) and
  every refusal. Any refusal stops the run before anything is written.
  `--execute` runs only the plan the last dry-run pinned: if the export, the
  selection, the copies or the environment changed, dry-run again.
- The endpoint is `--endpoint` or `ARTVENN_ADMIN_MCP_ENDPOINT`, by default the
  local Admin (`http://127.0.0.1:3002/api/mcp`). A Development run talks only to
  a loopback, `*.localhost` or `*.test` host. `--environment production` also
  needs an https endpoint and `--owner-approved-production`, which states the
  Owner's approval of that upload; nothing in this tool gives it.
- The key is `ARTVENN_ADMIN_MCP_KEY` or `--key-file` (chmod 600). It needs an
  operator AI key with the full profile on an Admin with `CMS_CATALOG_INGEST` on
  (`admin_whoami` shows `byteChannel.available`).

What it sends:

| Manifest                                                                                                                     | Catalog draft                                                                                             |
| ---------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------- |
| batch id + object key                                                                                                        | `catalogId` `intake-<40 hex>` and `sourceId` `intake-src-<40 hex>`, from domain-separated SHA-256         |
| `title`                                                                                                                      | `title`; `kind` is always `object` in manifest version 1                                                  |
| the object's photos, in order                                                                                                | its image list, with 拍摄范围, 物件部位, representatives and the alt text 「标题·拍摄范围·部位」          |
| photo content + copy recipe                                                                                                  | `mediaId` `intake-img-<40 hex>`: the same photo in a later batch is the same image                        |
| `evidence`, free-text `kind` (「类型：…」), `known` (「标签：值」), `links` (「关联：…」), `sources` (「来源：…」), 可见文字 | 依据 lines; a photo's `visibleText` becomes 「可见文字（第N张）：…」 on every record that lists the photo |
| `candidates` (「候选 …」), `open` (「待查：…」)                                                                              | 内部备注, at most 2,000 UTF-16 units; whole lines past that become 依据 lines with the same prefix        |
| `parent`; `relations`                                                                                                        | `part-of` (the sub-object is the source); typed relations as written                                      |

Never sent: `certainty`, `certaintyReason`, a photo's `observation`, `basis` and
`open`, `isContext`, and the review notes. A photo marked `upload: skip` is left
out, a `duplicateOf` photo stands for its original, and the 待归组 tray is not
uploaded. A photo several objects list is uploaded once, under the first object
in manifest order that lists it, and every other record lists the same image.

Each text is trimmed as JavaScript trims (Unicode white space, U+FEFF and U+3000
included), empty lines are dropped and lengths count UTF-16 units. An object
with more than 200 依据 lines or a line over 8,000 units, a lone surrogate, a
`part-of` chain deeper than 64, a mirrored EXIF orientation or a photo `sips`
cannot convert is refused.

Upload copies are made once and kept in `<batch>/upload/copies/`: JPEG at
quality 82, the long edge at most 4,096 px (never enlarged), HEIC converted, the
EXIF orientation and the manual rotation baked into the pixels. A `candidate` is
sent as it is when it is an upright JPEG and the photo has no manual rotation.

The order, each step reading the server first so that a repeat creates nothing:

1. Images: `media.ingest_verify` finds what is registered (an Admin that does
   not hash stored images, `CMS_CATALOG_INGEST_SERVER_SHA256=off`, is refused
   here, before any write); for the rest, `media.ingest_start` signs one staging
   address, the copy goes there directly, and a `media.ingest_complete` run
   registers them, 24 at a time (the Admin holds at most 32 open uploads per
   account; its hourly byte budget applies too).
2. Records: `editorial.read-draft` by `catalogId` finds what exists; the rest
   are created by one `editorial.save-draft` run, since binding a new
   `catalogId` and `sourceId` cannot be undone.
3. Relations: `list.relations` finds what exists; the rest go in
   `relation.create` calls of at most 100.
4. Read-back: each record compared with the plan (title and 内部备注 by their
   hashes; images with their order, representatives, alt, 拍摄范围 and 物件部位;
   every 依据 line), each image verified in storage, each relation present. A
   record already there with other content is never changed: the command reports
   it and ends `DONE_WITH_PROBLEMS` with exit status 1.

A run that ends without succeeding (failed, partial, expired or cancelled) is
never reused: the next invocation plans a new run for what is still missing.
Images whose bytes are still staged are not uploaded again; an image whose
staged bytes were lost (`INGEST_NOT_UPLOADED`) is staged again.

What needs the Owner: these runs are irreversible. When a run holds more targets
than the Owner's threshold, it waits: the command prints the run id and the
Admin page (`/admin/mcp-control`) where the Owner confirms it, and exits with
status 3. Run the same command again after the confirmation; an unconfirmed run
expires after 24 hours and is planned again. A Production upload, and turning on
`CMS_CATALOG_INGEST` there, are separate Owner approvals.

`<batch>/upload/journal-<target>.jsonl` (one per Admin endpoint and environment)
is append-only: run ids, states, codes, media ids and object keys. No key,
endpoint or staging address is printed or journaled.

## Safety

The workbench server binds to `127.0.0.1`, answers only requests that carry the
session cookie the page set, refuses a write from another origin, and has no
upload, publish or delete route. The only outbound network client is
`upload.py`, which talks to the Admin endpoint it is given and to the staging
addresses that Admin signs. It follows no redirect (one would carry the key to
another host) and uses no environment proxy.

## Tests

```sh
python3 -I -B scripts/intake/tests/run_all.py
node --test scripts/intake-workbench.test.mjs
```

The tests use a synthetic batch written to a temporary directory.
