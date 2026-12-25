import { androidApplicationId } from "../features/product-shell/android-open-in-app-url";

const headers = { "Cache-Control": "no-store" };
const dnsLabel = /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/;

const associationHost = (configured: string | undefined): string | null => {
  const host = configured?.trim().toLowerCase() ?? "";
  const labels = host.split(".");
  return host.length <= 253 &&
    labels.length >= 2 &&
    labels.every((label) => dnsLabel.test(label)) &&
    /[a-z]/.test(labels[labels.length - 1] ?? "")
    ? host
    : null;
};

const certificateFingerprint = (
  configured: string | undefined,
): string | null => {
  const value = configured?.trim() ?? "";
  if (
    !/^[0-9a-f]{64}$/i.test(value) &&
    !/^(?:[0-9a-f]{2}:){31}[0-9a-f]{2}$/i.test(value)
  )
    return null;
  const hex = value.replaceAll(":", "").toUpperCase();
  if (/^0+$/.test(hex)) return null;
  return hex.match(/../g)?.join(":") ?? null;
};

interface AndroidAppLinksConfiguration {
  readonly production: boolean;
  readonly host: string | undefined;
  readonly fingerprint: string | undefined;
}

const configuredAndroidAppLinks = (): AndroidAppLinksConfiguration => ({
  production: process.env.NODE_ENV === "production",
  host: process.env.ARTVENN_ANDROID_APP_LINK_HOST,
  fingerprint: process.env.ARTVENN_ANDROID_APP_LINK_CERT_SHA256,
});

const matchAssociation = (
  requestHost: string | null,
  configuration: AndroidAppLinksConfiguration,
) => {
  const host = associationHost(configuration.host);
  const certificate = certificateFingerprint(configuration.fingerprint);
  if (
    !configuration.production ||
    host === null ||
    !certificate ||
    requestHost?.toLowerCase() !== host
  ) {
    return null;
  }
  return { host, certificate };
};

/** Share the DAL host/certificate gate. No certificate is passed to the page. */
export function androidOpenInAppHost(
  requestHeaders: Pick<Headers, "get">,
  configuration = configuredAndroidAppLinks(),
): string | null {
  if (!/\bAndroid\b/i.test(requestHeaders.get("user-agent") ?? "")) return null;
  return (
    matchAssociation(requestHeaders.get("host"), configuration)?.host ?? null
  );
}

export function androidAppLinksResponse(
  request: Request,
  configuration = configuredAndroidAppLinks(),
): Response {
  // Preserve Host at the formal proxy. A request's URL may carry the
  // internal listener origin; forwarded-host headers aren't used here.
  const requestHost = request.headers.get("host") ?? new URL(request.url).host;
  const association = matchAssociation(requestHost, configuration);
  if (association === null) return new Response(null, { status: 404, headers });

  return Response.json(
    [
      {
        relation: ["delegate_permission/common.handle_all_urls"],
        target: {
          namespace: "android_app",
          package_name: androidApplicationId,
          sha256_cert_fingerprints: [association.certificate],
        },
      },
    ],
    { headers },
  );
}
