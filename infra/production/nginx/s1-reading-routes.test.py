"""Run the S1 dispatch map in an isolated local Nginx container."""

from pathlib import Path
import shlex
import subprocess


APP = "/v1/community"
AUTHOR = "user-0123456789abcdef0123456789abcdef"
MEDIA = "user-media-0123456789abcdef0123456789abcdef"
WORK = "work-0123456789abcdef0123456789abcdef"
ARTICLE = "article-0123456789abcdef0123456789abcdef"
COLLECTION = "collection-0123456789abcdef0123456789abcdef"
THREAD = "thread-0123456789abcdef0123456789abcdef"
LOGIN = f"{APP}/auth/passwords/login"
TIMELINE = f"{APP}/timeline"
AUTHOR_PATH = f"{APP}/authors/{AUTHOR}"
MEDIA_PATH = f"{APP}/media/{MEDIA}"
ARTICLES = f"{APP}/editorial/articles"
COLLECTIONS = f"{APP}/editorial/collections"
THREADS = f"{APP}/threads"
ZOOM = "/v1/catalog/fixture-catalog/media/fixture-media/zoom-blocks"


def nginx_config(routes):
    # Source and auth responses are synthetic. Only the candidate route map
    # is taken from the project and evaluated with real Nginx.
    return f"""pid /tmp/nginx.pid;
error_log /dev/stderr warn;
events {{}}
http {{
    access_log off;
    map_hash_bucket_size 128;
    {routes}
    server {{
        listen 127.0.0.1:18081;
        server_name s1.fixture.test;
        if ($host != s1.fixture.test) {{ return 403; }}
        if ($http_x_fixture_peer != permitted) {{ return 403; }}
        if ($artvenn_s1_route = blocked) {{ return 404; }}
        location / {{
            proxy_set_header X-Fixture-Dispatch $artvenn_s1_route;
            proxy_pass http://127.0.0.1:18082/;
        }}
    }}
    server {{
        listen 127.0.0.1:18082;
        default_type application/json;
        add_header X-Fixture-Dispatch $http_x_fixture_dispatch always;
        if ($http_x_fixture_dispatch = login) {{ return 401 '{{"error":"auth"}}'; }}
        if ($http_x_fixture_actor = private) {{ return 404 '{{"error":"private"}}'; }}
        return 200 '{{"data":"fixture"}}';
    }}
}}
"""


PROBE = r"""
request() {
    {
        printf '%s %s HTTP/1.1\r\nHost: %s\r\nX-Fixture-Peer: %s\r\nX-Fixture-Actor: %s\r\nContent-Length: 0\r\nConnection: close\r\n\r\n' "$1" "$2" "$3" "$4" "$5"
        # Alpine BusyBox nc stops with stdin EOF, so give tiny replies time to arrive.
        sleep 0.07
    } | nc -w 3 127.0.0.1 18081 | tr -d '\r' | awk '
        /^HTTP\// { code=$2 }
        /^X-Fixture-Dispatch: / { dispatch=$2 }
        /^Content-Type: / { type=$2 }
        END { print code, dispatch=="" ? "-" : dispatch, type }
    '
}
check() {
    actual=$(request "$1" "$2" "$4" "$5" "$6")
    if [ "$actual" != "$3" ]; then
        printf '%s\n' "$1 $2 expected $3; got $actual" >&2
        exit 1
    fi
}
"""


def test_rows():
    for path in (
        f"{APP}/access",
        f"{APP}/auth/capabilities",
        "/v1/me",
        "/v1/catalog",
        "/v1/catalog/fixture-item",
        f"{APP}/discover",
        f"{APP}/discover/interests",
        f"{APP}/works/{WORK}",
        AUTHOR_PATH,
        f"{AUTHOR_PATH}/works",
        f"{APP}/content/work/{WORK}/card",
        f"{APP}/content/work/{WORK}/state",
        f"{APP}/discussion/work/{WORK}",
        f"{APP}/publishing/media/media-item-abcdef/display/base",
        TIMELINE,
        f"{TIMELINE}/post-counts",
        f"{TIMELINE}/fixture-era/posts",
        f"{APP}/content/work/{WORK}/timeline-entry",
        f"{APP}/content/catalog/fixture-catalog/timeline-entry",
        f"{AUTHOR_PATH}/favorites?page=1",
        f"{AUTHOR_PATH}/likes",
        *(f"{MEDIA_PATH}/{variant}" for variant in (
            "avatar-128", "avatar-512", "background-960", "background-1600"
        )),
    ):
        yield "GET", path, "200 read application/json"
    for path in (
        f"{ARTICLES}?presentation=news&page=1",
        f"{ARTICLES}?presentation=academic",
        f"{ARTICLES}/{ARTICLE}",
        f"{COLLECTIONS}/{COLLECTION}",
        "/v1/catalog-search?q=%E7%A2%91",
        ZOOM,
        f"/v1/catalog/{'a' * 128}/media/{'b' * 128}/zoom-blocks",
        f"{THREADS}?page=1",
        f"{THREADS}/{THREAD}",
        f"{THREADS}/{THREAD}/posts?page=1",
    ):
        yield "GET", path, "200 read application/json"
    for path in (
        f"{ARTICLES}/{ARTICLE}",
        f"{COLLECTIONS}/{COLLECTION}",
        ZOOM,
        f"{THREADS}/{THREAD}",
    ):
        yield "GET", path, "404 read application/json", "s1.fixture.test", "permitted", "private"
    yield "POST", f"{APP}/discover/queue", "200 read application/json"
    yield "POST", LOGIN, "401 login application/json"
    yield "GET", f"{AUTHOR_PATH}/likes", "404 read application/json", "s1.fixture.test", "permitted", "private"
    yield "GET", TIMELINE, "403 - text/html", "s1.fixture.test", "outside"
    yield "GET", TIMELINE, "403 - text/html", "wrong.fixture.test"
    for method, path in (
        ("GET", LOGIN),
        ("POST", TIMELINE),
        ("GET", f"{TIMELINE}/{('a' * 65)}/posts"),
        ("GET", f"{TIMELINE}/unlisted"),
        ("GET", f"{APP}/Timeline"),
        ("GET", f"{APP}/content/inscription/fixture-catalog/timeline-entry"),
        ("GET", f"{APP}/content/work/bad-id/timeline-entry"),
        ("GET", f"{APP}/authors/bad-id/favorites"),
        ("GET", f"{APP}/authors/user-ABCDEF0123456789ABCDEF0123456789/likes"),
        ("GET", f"{AUTHOR_PATH}/following"),
        ("PATCH", AUTHOR_PATH),
        ("GET", f"{APP}/media/media-item-abcdef/avatar-128"),
        ("GET", MEDIA_PATH),
        ("GET", f"{MEDIA_PATH}/full"),
        ("GET", f"{MEDIA_PATH}/avatar-128/extra"),
        ("HEAD", f"{MEDIA_PATH}/avatar-128"),
        ("POST", f"{MEDIA_PATH}/avatar-128"),
        ("POST", f"{APP}/publishing/direct-uploads/fixture"),
        ("GET", f"{APP}/messages"),
        ("GET", f"{APP}/notifications"),
        ("GET", COLLECTIONS),
        ("GET", f"{ARTICLES}/private-draft"),
        ("GET", f"{ARTICLES}/{ARTICLE}/draft"),
        ("GET", f"{COLLECTIONS}/collection-bad"),
        ("GET", f"{THREADS}/thread-bad"),
        ("GET", f"{THREADS}/{THREAD}/read"),
        ("GET", f"{THREADS}/{THREAD}/posts/extra"),
        ("POST", THREADS),
        ("POST", f"{THREADS}/{THREAD}/read"),
        ("HEAD", f"{THREADS}/{THREAD}/posts"),
        ("POST", ARTICLES),
        ("GET", f"/v1/catalog/{'a' * 129}/media/fixture-media/zoom-blocks"),
        ("GET", f"/v1/catalog/fixture-catalog/media/{'b' * 129}/zoom-blocks"),
        ("GET", "/v1/catalog/fixture-catalog/media/fixture-media/master"),
        ("GET", "/v1/catalog/fixture-catalog/media/fixture-media/zoom-blocks/extra"),
        ("HEAD", ZOOM),
        ("POST", ZOOM),
        ("POST", "/v1/catalog-search?q=fixture"),
        ("GET", "/v1/catalog-search/extra"),
        ("GET", "/internal/community/catalog-delivery/readiness"),
    ):
        yield method, path, "404 - text/html"


def main():
    routes = Path(__file__).with_name("s1-reading-routes.conf").read_text()
    script = [
        "set -eu",
        "cat >/tmp/fixture.conf <<'FIXTURE'",
        nginx_config(routes),
        "FIXTURE",
        "nginx -t -c /tmp/fixture.conf",
        "nginx -c /tmp/fixture.conf",
        "trap 'nginx -s stop -c /tmp/fixture.conf' EXIT",
        PROBE,
    ]
    tests = list(test_rows())
    for method, path, output, *overrides in tests:
        extra = ("s1.fixture.test", "permitted", "public")
        args = (method, path, output, *overrides, *extra[len(overrides):])
        script.append("check " + shlex.join(args))
    subprocess.run(
        ["docker", "run", "--rm", "--pull", "never", "--network", "none", "-i",
         "--entrypoint", "sh", "nginx:1.28-alpine", "-s"],
        input="\n".join(script) + "\n", text=True, check=True, timeout=30,
    )
    print(f"Passed {len(tests)} isolated Nginx routing checks")


if __name__ == "__main__":
    main()
