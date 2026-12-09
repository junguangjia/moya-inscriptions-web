import { androidAppLinksResponse } from "../../android-app-links-response";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

export const GET = (request: Request) => androidAppLinksResponse(request);
