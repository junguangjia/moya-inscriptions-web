import { randomUUID } from "node:crypto";
import process from "node:process";
import { constants } from "node:fs";
import { chmod, mkdir, open, rename } from "node:fs/promises";
import path from "node:path";

// Private JSON input and atomic private output for the Catalog workflow.
// Moved unchanged from the retired scripts/curation/adapter.mjs.

const fail = (code) => {
  throw Object.assign(new Error(code), { code });
};

export async function privateJSON(file, maximum = 32 * 1024 * 1024) {
  const handle = await open(file, constants.O_RDONLY | constants.O_NOFOLLOW);
  try {
    const info = await handle.stat();
    if (
      !info.isFile() ||
      info.size > maximum ||
      info.mode & 0o077 ||
      info.uid !== process.getuid()
    )
      fail("PRIVATE_INPUT_INVALID");
    const bytes = await handle.readFile();
    if (bytes.length > maximum) fail("PRIVATE_INPUT_INVALID");
    try {
      return JSON.parse(bytes.toString("utf8"));
    } catch {
      fail("JSON_INVALID");
    }
  } finally {
    await handle.close();
  }
}

export async function atomicPrivateJSON(file, value) {
  await mkdir(path.dirname(file), { recursive: true, mode: 0o700 });
  const temporary = `${file}.${randomUUID()}.tmp`;
  const handle = await open(temporary, "wx", 0o600);
  try {
    await handle.writeFile(`${JSON.stringify(value, null, 2)}\n`);
    await handle.sync();
  } finally {
    await handle.close();
  }
  await rename(temporary, file);
  await chmod(file, 0o600);
}
