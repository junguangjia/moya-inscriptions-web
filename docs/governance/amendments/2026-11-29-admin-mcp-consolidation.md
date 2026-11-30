# Owner Amendment — Admin MCP consolidation (task B)

- Status: Signed by the Owner on 2026-11-29 (「可以签」). The signature covers
  this amendment, including item 2 as changed by the Agent Administration V1
  retirement PR stacked on it; merges and any release stay separate approvals.
  It takes effect when the PR that carries it merges.
- Effective date: at that merge.
- Authority: the Owner's instructions of 2026-11-29, quoted in section 1,
  recorded on Issue #355 (comment of 2026-11-29) and in Issues #429 and #430.
- Applies to: Admin, the authorization service (the Admin issuer,
  `services/agent-authorization`), the Backend and its community PostgreSQL
  adapters (item 2 only), contracts, tests, CI and documentation, in Development
  and Production. It authorizes code removal, one CMS migration in a later
  release that drops the legacy plugin tool columns (item 1), and documentation
  changes. Each Production deployment, migration and configuration change stays
  a separate Owner approval under the 2026-08-24 amendment.
- Record: `docs/development/admin-mcp-completion-v1.md`, whose header, Behavior
  Matrix, section 20 and section 22 note what this withdraws.

## 1. Owner instructions

> 我觉的没必要做私有，为什么不在本地通过ai整理好了再上传，包括图片，内容，以及以后为算法服务的信息和联系

> 那你就先负责任务B吧

> 把上传任务和catalog的问题分别先放进issue。这个任务专注mcp

On Agent Administration V1 (item 2):

> 那就删掉吧，单独开PR

## 2. What changes

1. **One machine interface.** The native Admin MCP (`admin_*` tools on
   `/api/mcp`, reached through the login door or an `ai_operator` key) is the
   only Admin MCP surface. The Payload plugin's legacy tools are removed: the
   five `editorial_*` tools (2026-09-08) and the ten `artvenn_*` tools
   (2026-09-16 amendment). The plugin itself stays, because it owns the
   `/api/mcp` endpoint and the MCP key collection the native path uses; on its
   path a key keeps `admin_whoami`. Each removed tool's permission column on the
   key collection stays, unused, until a CMS migration drops it in a later
   release: a release migration runs while the earlier Admin still reads those
   columns, so it only adds
   (`tests/unit/architecture/cms-migration-extractable.test.ts`). Editorial
   batches keep the automation REST key and `scripts/editorial/batch.mjs`.

   The Development-only `read-only` and `management` connection presets of Agent
   Connections V1 (Issue #141) are retired with the `artvenn_*` tools they
   served, so `operator` is the only preset: a consented connection reaches the
   native tools through the login door, in Development as in Production, and the
   plugin path admits no connection token. The authorization service runs the
   `operator` profile whatever the environment; Production never reads
   `AGENT_AUTHORIZATION_PROFILE`, and Development refuses `read-only` or
   `management` there by name (`PROFILE_RETIRED`) rather than mapping it to
   another profile. The database keeps accepting the retired values in rows
   written before this amendment, since a release migration only adds; the Admin
   refuses a grant frozen under one (`CONNECTION_PRESET_RETIRED`), and nothing
   writes one. The AI connections page's Development read-only view and its
   `/agent-connections/start` route, the connection-time provisioning of a
   machine principal, and the `artvenn-admin` skill go with them. The
   Development acceptance (`scripts/editorial/verify-agent-connections.mjs`)
   runs the login door's sequence only.

2. **Agent Administration V1 retired.** The Owner decided on 2026-11-29 to
   delete it, in a PR of its own. The Development-only machine-principal
   boundary of the 2026-09-16 amendment loses its MCP tools and its connection
   presets under item 1, and its Development-only code is removed: the Backend
   agent boundary (`/internal/community/agent/*`) and
   `AgentAdministrationService`, the PostgreSQL adapter, the execution fence and
   the ordered recommendation command only it called, the Admin "AI 操作" page
   and its operator endpoints, the `users.agentPrincipal` field, their contracts
   and their tests. Production never composed it, so nothing changes there. The
   community tables `agent_principals`, `agent_delegations` and
   `agent_operations`, the `users.agent_principal` column and every community
   and Payload migration stay as history: migrations only add, and removing the
   field needs no migration (`push:false`). A later `cms:migrate:create` must
   not drop that column; dropping it needs its own Owner approval. The
   2026-09-16 amendment is superseded by this item; its text stays as the
   record. `agent/*` keeps answering 403 to an AI credential by default deny.
3. **No local companion.** The 2026-11-03 amendment's transfer door
   `/api/mcp-transfer/*` and local companion `artvenn-files` (eight `files_*`
   tools: upload, download, import, status, render preview, master plan, master
   attach, account provision) are withdrawn. None was built. File work moves to
   the local AI organization and one upload command of Issue #429, which uses
   the existing upload paths; MCP keeps reading and writing records. The three
   registry ops that needed the companion are removed: `media.register_upload`
   (a stored object is registered with `media.register_existing`),
   `ops.master.attach` (stored master bytes attach with
   `ops.master.attach_existing`) and `ops.account.provision` (a password never
   travels in a tool result; the existing CLI provisions accounts). The Admin
   surfaces that pointed at a companion tool are listed as outside parity. The
   `byteChannel` field of `admin_whoami` reports no byte channel, in the same
   shape as before (`available: false`).
4. **Timeline writes stay plain calls.** The four timeline writes
   (`community.create-timeline-entry`, `update-timeline-entry`,
   `reorder-timeline`, `set-timeline-post`) run only as plain `admin_execute`
   calls of up to 100 targets; larger lists are split by the caller. This is an
   exception to the frozen Behavior Matrix row "Reversible op on more than 100
   targets or by selector → preview, then resumable run; no quantity cap" of
   `docs/development/admin-mcp-completion-v1.md`, made so that their receipt key
   stays the one the 2026-11-06 amendment traces.
5. **Codex as a client.** Codex connects through the existing login door, as the
   2026-11-05 amendment already allows; no server change.

## 3. What stays

- The native tools, `admin_preview` and the irreversible run engine (S8), the
  login door, the AI connections page, the control page and its audit.
- The Article authoring MCP for public authors (Backend) is not changed.
- Every Production gate of the 2026-08-24 amendment.

## 4. Moved out of #355

- Local organization and upload: Issue #429.
- Storage of photo roles, object relations and private evidence (the Owner
  decided on 2026-11-29 that certainty tiers stay local and are not stored), and
  the empty `filterMetadata` problem: Issue #430. When its model is built, MCP
  gains read and write ops for it as registry entries under this amendment's
  item 1.
- The catalog-import, P5 and pilot surfaces: retired by the 2026-11-29
  catalog-import retirement amendment (PR #427).
