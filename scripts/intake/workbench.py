"""The review workbench: a loopback page over one batch directory.

It answers only this machine, only with the session cookie it set, and only writes inside the batch's `state/` and
`cache/` directories. There is no upload, publish or delete route.
"""
import json
import pathlib
import re
import secrets
import sys
import threading
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

import grouping
import manifest as manifest_format
import previews

HERE = pathlib.Path(__file__).resolve().parent
UI = HERE / 'ui'
STATIC = {'/app.js': 'text/javascript; charset=utf-8', '/grouping.js': 'text/javascript; charset=utf-8',
          '/style.css': 'text/css; charset=utf-8', '/grouping.css': 'text/css; charset=utf-8'}
# One cookie per port, so two batches open at once do not sign each other out.
COOKIE = 'artvenn_intake_%d'
CSP = ("default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; "
       "object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
WRITES = {'/api/grouping/preview': grouping.preview, '/api/grouping/commit': grouping.commit,
          '/api/grouping/undo': grouping.undo}
BODY_LIMIT = 1_500_000


class Batch:
    """One batch directory: the manifest (reloaded when the agent rewrites it), the state and the previews."""

    def __init__(self, batch_dir, read_only=False, render=None):
        self.dir = pathlib.Path(batch_dir).resolve()
        self.read_only = read_only
        self.state = self.dir / 'state'
        self.lock = threading.RLock()
        self.stamp = None
        self.render = render
        self.reload()

    def reload(self):
        """Load the manifest again when its file changed. Returns True when it did."""
        path = self.dir / 'manifest.json'
        stat = path.stat() if path.is_file() else None
        stamp = (stat.st_mtime_ns, stat.st_size) if stat else None
        if stamp is not None and stamp == self.stamp:
            return False
        loaded = manifest_format.load(self.dir)
        self.manifest = loaded
        self.stamp = stamp
        self.photos = {photo['index']: photo for photo in loaded['photos']}
        self.photo_ids = sorted(self.photos)
        self.base = manifest_format.to_groups(loaded)
        self.previews = previews.Previews(self.dir / 'cache', manifest_format.source_root(self.dir, loaded),
                                          render=self.render)
        return True

    def projection(self):
        return grouping.project(self.base, self.photo_ids, self.state)

    def data(self):
        with self.lock:
            self.reload()
            view = self.projection()
            groups = view['groups']
            memberships = {}
            for group in groups:
                for index in group['indices']:
                    memberships.setdefault(index, []).append(group['key'])
            photos = []
            for index in self.photo_ids:
                photo = self.photos[index]
                candidate = photo.get('candidate')
                photos.append({
                    'index': index, 'name': photo['path'], 'time': photo.get('capturedAt'),
                    'camera': photo.get('camera') or '', 'lens': photo.get('lens') or '',
                    'width': photo.get('width'), 'height': photo.get('height'), 'bytes': photo['bytes'],
                    'hash': photo['sha256'], 'rotation': photo.get('rotation', 0),
                    'duplicateOf': photo.get('duplicateOf'), 'livePair': photo.get('livePairOf', []),
                    'candidate': {k: candidate.get(k) for k in ('bytes', 'width', 'height')} if candidate else None,
                    'upload': photo.get('upload', 'keep'), 'uploadNote': photo.get('uploadNote') or '',
                    'observation': photo.get('observation') or '', 'visibleText': photo.get('visibleText') or '',
                    'basis': photo.get('basis', []), 'open': photo.get('open', []),
                    'groups': memberships.get(index, []),
                })
            history = view['history'][-30:]
            return {
                'readOnly': self.read_only,
                'batch': {'id': self.manifest['batch']['id'], 'title': self.manifest['batch']['title']},
                'grouping': {k: v for k, v in view.items() if k not in ('groups', 'history')},
                'history': history, 'groups': groups, 'photos': photos,
                'vocabulary': {
                    'scopes': manifest_format.SCOPES, 'certainty': manifest_format.CERTAINTY,
                    'relations': {key: {'label': value['label'], 'reverse': value['reverse']}
                                  for key, value in manifest_format.RELATIONS.items()},
                },
            }

    def write(self, path, body):
        with self.lock:
            self.reload()
            return WRITES[path](body, self.base, self.photo_ids, self.state)

    def exported(self):
        with self.lock:
            self.reload()
            view = self.projection()
            result = manifest_format.from_groups(self.manifest, view['groups'])
            result['review'] = {
                'revision': view['revision'],
                'objects': len(result['objects']),
                'reviewedObjects': sum(1 for obj in result['objects'] if obj['review']['reviewed']),
                'unassignedPhotos': sum(len(obj['photos']) for obj in result['objects'] if obj['review']['unassigned']),
                'manifestChangedSinceLastSave': view['baseChangedSinceSave'],
            }
            return result

    def image(self, kind, index):
        photo = self.photos.get(index)
        if photo is None:
            return None
        if kind == 'candidate':
            candidate = photo.get('candidate')
            if not candidate:
                return None
            path = self.dir / candidate['path']
            if not path.is_file() or path.is_symlink() or path.stat().st_size != candidate['bytes']:
                raise previews.PreviewError('CANDIDATE_MISSING_OR_CHANGED')
            return path, previews.BROWSER_SUFFIXES.get(path.suffix.lower(), 'image/jpeg')
        return self.previews.path(photo, kind)


def handler_for(batch, token):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = 'HTTP/1.1'

        def log_message(self, *args):
            pass

        def _send(self, status, body, content_type, cookie=False, cache=False):
            self.send_response(status)
            self.send_header('Cache-Control', 'private, max-age=86400, immutable' if cache else 'no-store')
            self.send_header('X-Content-Type-Options', 'nosniff')
            self.send_header('Referrer-Policy', 'no-referrer')
            self.send_header('Content-Type', content_type)
            self.send_header('Content-Length', str(len(body)))
            if cookie:
                self.send_header('Set-Cookie', '%s=%s; HttpOnly; SameSite=Strict; Path=/'
                                 % (COOKIE % self.server.server_port, token))
                self.send_header('Content-Security-Policy', CSP)
            self.end_headers()
            self.wfile.write(body)

        def _json(self, value, status=200):
            body = json.dumps(value, ensure_ascii=False, separators=(',', ':')).encode()
            self._send(status, body, 'application/json; charset=utf-8')

        def _local(self):
            port = self.server.server_port
            return self.headers.get('Host') in ('127.0.0.1:%d' % port, 'localhost:%d' % port)

        def _session(self):
            try:
                cookie = SimpleCookie(self.headers.get('Cookie', ''))
                name = COOKIE % self.server.server_port
                return name in cookie and secrets.compare_digest(cookie[name].value, token)
            except Exception:
                return False

        def do_GET(self):
            if not self._local():
                return self._json({'error': 'LOCAL_HOST_REQUIRED'}, 403)
            path = urlsplit(self.path).path
            if path == '/':
                return self._send(200, (UI / 'index.html').read_bytes(), 'text/html; charset=utf-8', cookie=True)
            if not self._session():
                return self._json({'error': 'LOCAL_SESSION_REQUIRED'}, 403)
            if path in STATIC:
                return self._send(200, (UI / path[1:]).read_bytes(), STATIC[path])
            try:
                if path == '/api/data':
                    return self._json(batch.data())
                if path == '/api/export':
                    return self._json(batch.exported())
            except manifest_format.ManifestError as error:
                return self._json({'error': 'MANIFEST_INVALID', 'problems': error.problems[:20]}, 409)
            except grouping.GroupingError as error:
                return self._json({'error': str(error)}, 409)
            media = re.fullmatch(r'/(thumb|photo|full|candidate)/(\d{1,9})', path)
            if not media:
                return self._json({'error': 'NOT_FOUND'}, 404)
            try:
                found = batch.image(media[1], int(media[2]))
            except (previews.PreviewError, OSError, TimeoutError) as error:
                return self._json({'error': str(error) or 'PREVIEW_FAILED'}, 409)
            if found is None:
                return self._json({'error': 'NOT_FOUND'}, 404)
            file, content_type = found
            try:
                size = file.stat().st_size
                self.send_response(200)
                # A reading copy is named by content hash and rotation, so the browser may keep it.
                self.send_header('Cache-Control', 'private, max-age=3600')
                self.send_header('X-Content-Type-Options', 'nosniff')
                self.send_header('Referrer-Policy', 'no-referrer')
                self.send_header('Content-Type', content_type)
                self.send_header('Content-Length', str(size))
                self.end_headers()
                with file.open('rb') as stream:
                    while True:
                        chunk = stream.read(256 * 1024)
                        if not chunk:
                            break
                        self.wfile.write(chunk)
            except (BrokenPipeError, ConnectionResetError):
                self.close_connection = True

        def do_POST(self):
            origin = 'http://127.0.0.1:%d' % self.server.server_port
            other = 'http://localhost:%d' % self.server.server_port
            if not self._local() or not self._session() or self.headers.get('Origin') not in (origin, other) \
                    or self.headers.get('Content-Type', '').split(';')[0].strip() != 'application/json':
                self.close_connection = True
                return self._json({'error': 'LOCAL_ORIGIN_REQUIRED'}, 403)
            path = urlsplit(self.path).path
            try:
                size = int(self.headers.get('Content-Length', '0'))
            except ValueError:
                size = 0
            if size < 1 or size > BODY_LIMIT:
                self.close_connection = True
                return self._json({'error': 'BODY_SIZE_LIMIT'}, 400)
            raw = self.rfile.read(size)
            if path not in WRITES:
                return self._json({'error': 'ACTION_NOT_AVAILABLE'}, 404)
            if batch.read_only and path != '/api/grouping/preview':
                return self._json({'error': 'REVIEW_READ_ONLY'}, 409)
            try:
                self._json(batch.write(path, json.loads(raw)))
            except grouping.GroupingError as error:
                self._json({'error': str(error)}, 409)
            except manifest_format.ManifestError as error:
                self._json({'error': 'MANIFEST_INVALID', 'problems': error.problems[:20]}, 409)
            except (ValueError, KeyError, TypeError):
                self._json({'error': 'INVALID_REQUEST'}, 400)
            except Exception:
                self._json({'error': 'LOCAL_SAVE_FAILED'}, 500)

    return Handler


class LoopbackServer(ThreadingHTTPServer):
    daemon_threads = True

    def handle_error(self, request, client_address):
        # A browser that drops a connection is not an error worth a traceback.
        if not isinstance(sys.exc_info()[1], (ConnectionError, TimeoutError)):
            super().handle_error(request, client_address)


def serve(batch_dir, port=0, read_only=False, render=None):
    """A server bound to loopback for one batch. The caller runs `serve_forever()` and closes it."""
    batch = Batch(batch_dir, read_only=read_only, render=render)
    token = secrets.token_urlsafe(32)
    server = LoopbackServer(('127.0.0.1', port), handler_for(batch, token))
    server.batch = batch
    return server
