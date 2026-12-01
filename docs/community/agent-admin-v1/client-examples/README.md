# Agent Administration V1 — inert client configuration examples (retired)

> **Retired on 2026-11-29.** The
> [2026-11-29 Admin MCP consolidation amendment](../../../governance/amendments/2026-11-29-admin-mcp-consolidation.md)
> (signed by the Owner on 2026-11-29) removed the plugin's `artvenn_*` tools and
> the `artvenn-admin` skill these examples were written for, so a key configured
> this way reaches `admin_whoami` alone. Do not use them. A tool connects
> through the login door instead: one address and a sign-in, as
> [the integration guide](../../agent-connections-v1/integration.md) describes.
> The examples below are kept as the record of the retired design.

These examples contain no working credential and point at a loopback Development
Admin.

**Use the Admin's port, whichever one your Admin is actually listening on.** The
Admin is what serves `/api/mcp`; the Backend does not, so a client pointed at
the Backend fails to connect rather than falling back. In the ordinary
development topology the Admin is `3002` and the Backend is `3001`. A task-owned
QA environment usually runs its own Admin on its own port — this task's is
`3442` — and there the QA port is the correct one. Check what is listening
before copying a number out of this file.

Nothing here activates access, and since 2026-11-29 nothing here can: the
`artvenn_*` tools these examples list no longer exist, so there is no tool to
enable on a key.

The Authorization header value is the scheme word the Payload MCP plugin expects
(`Bearer`), one space, and the MCP API key. Supply it through the client's own
secret storage in place of `REPLACE_WITH_AUTHORIZATION_HEADER`; never commit a
real key, never paste it into chat.

## Generic MCP client (streamable HTTP; the Payload MCP API key as a bearer token)

```json
{
  "$comment": "Inert example. No credential. Development Admin over loopback only.",
  "servers": {
    "artvenn-admin-development": {
      "type": "http",
      "url": "http://127.0.0.1:3002/api/mcp",
      "headers": {
        "Authorization": "REPLACE_WITH_AUTHORIZATION_HEADER"
      },
      "tools": [
        "artvenn_users_find",
        "artvenn_content_search",
        "artvenn_comments_query",
        "artvenn_comments_read",
        "artvenn_comments_prepare",
        "artvenn_featured_prepare",
        "artvenn_operations_execute",
        "artvenn_operations_get",
        "artvenn_operations_cancel",
        "artvenn_operations_prepare_undo"
      ]
    }
  }
}
```

## Claude Code `mcpServers`

```json
{
  "$comment": "Inert example for Claude Code's mcpServers. No credential; Development only.",
  "mcpServers": {
    "artvenn-admin-development": {
      "type": "http",
      "url": "http://127.0.0.1:3002/api/mcp",
      "headers": {
        "Authorization": "REPLACE_WITH_AUTHORIZATION_HEADER"
      }
    }
  }
}
```
