import { describe, expect, it, vi } from "vitest";
import {
  androidAppLinksResponse,
  androidOpenInAppHost,
} from "./android-app-links-response";

describe("Android App Links association", () => {
  const fingerprint = Array.from({ length: 32 }, (_, index) =>
    index.toString(16).padStart(2, "0"),
  ).join(":");
  const request = (host = "archive.example") =>
    new Request("http://internal.invalid:3000/.well-known/assetlinks.json", {
      headers: { Host: host, "X-Forwarded-Host": "archive.example" },
    });

  const configuration = {
    production: true,
    host: "archive.example",
    fingerprint: undefined,
  };

  it("returns 404 for absent, zero or malformed certificate fingerprints", () => {
    expect(androidAppLinksResponse(request(), configuration).status).toBe(404);
    for (const invalid of ["AB:CD", "0".repeat(64), fingerprint + ":00"]) {
      const response = androidAppLinksResponse(request(), {
        ...configuration,
        fingerprint: invalid,
      });
      expect(response.status).toBe(404);
      expect(response.headers.get("cache-control")).toBe("no-store");
    }
  });

  it("serves only the configured Host and never enables Development", () => {
    const configured = { ...configuration, fingerprint };
    expect(
      androidAppLinksResponse(request("other.example"), configured).status,
    ).toBe(404);
    expect(
      androidAppLinksResponse(request(), { ...configured, host: "*.example" })
        .status,
    ).toBe(404);
    expect(
      androidAppLinksResponse(request(), { ...configured, production: false })
        .status,
    ).toBe(404);
  });

  it("offers manual launch only to Android on the configured certified host", () => {
    const android = new Headers({
      host: "archive.example",
      "user-agent": "Mozilla/5.0 (Linux; Android 14)",
    });
    const configured = { ...configuration, fingerprint };
    expect(androidOpenInAppHost(android, configured)).toBe("archive.example");
    expect(androidOpenInAppHost(android, configuration)).toBeNull();
    expect(
      androidOpenInAppHost(android, { ...configured, production: false }),
    ).toBeNull();
    android.set("host", "wrong.example");
    android.set("x-forwarded-host", "archive.example");
    expect(androidOpenInAppHost(android, configured)).toBeNull();
    android.set("host", "archive.example");
    android.set("user-agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0)");
    expect(androidOpenInAppHost(android, configured)).toBeNull();
  });

  it("shares the existing SHA-256 environment input with the DAL route", () => {
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("ARTVENN_ANDROID_APP_LINK_HOST", "archive.example");
    vi.stubEnv("ARTVENN_ANDROID_APP_LINK_CERT_SHA256", fingerprint);
    try {
      const android = request();
      android.headers.set("user-agent", "Android 14");
      expect(androidAppLinksResponse(android).status).toBe(200);
      expect(androidOpenInAppHost(android.headers)).toBe("archive.example");
    } finally {
      vi.unstubAllEnvs();
    }
  });

  it.each([fingerprint, fingerprint.replaceAll(":", "")])(
    "serves canonical public Digital Asset Links JSON without redirects",
    async (input) => {
      const response = androidAppLinksResponse(request(), {
        ...configuration,
        fingerprint: input,
      });
      expect(response.status).toBe(200);
      expect(response.headers.get("location")).toBeNull();
      expect(response.headers.get("content-type")).toContain(
        "application/json",
      );
      expect(response.headers.get("cache-control")).toBe("no-store");
      expect(await response.json()).toEqual([
        {
          relation: ["delegate_permission/common.handle_all_urls"],
          target: {
            namespace: "android_app",
            package_name: "com.artvenn.app",
            sha256_cert_fingerprints: [fingerprint.toUpperCase()],
          },
        },
      ]);
    },
  );
});
