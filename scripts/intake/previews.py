"""Reading copies of the source photos, made on demand and kept in the batch's cache directory.

The source files are opened read-only. A copy is named after the photo's content hash, its rotation and its size, so
a changed rotation or a changed source never serves a stale picture. The cache can be deleted at any time.

macOS `sips` does the work (it reads JPEG, HEIC, PNG and TIFF and keeps the colour profile). `sips` keeps the EXIF
orientation tag and rotates the pixels by the angle asked, so a browser shows the photo upright and then turned
clockwise by `rotation`. Mirrored EXIF orientations (2, 4, 5, 7) are not corrected.
"""
import os
import pathlib
import shutil
import subprocess
import threading
import uuid

# name: (longest edge in pixels or None for the full size, JPEG quality)
KINDS = {'thumb': (480, 72), 'photo': (2400, 84), 'full': (None, 90)}
BROWSER_SUFFIXES = {'.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png'}


class PreviewError(RuntimeError):
    pass


def sips_render(source, destination, edge, quality, rotation):
    command = ['/usr/bin/sips', '-s', 'format', 'jpeg', '-s', 'formatOptions', str(quality)]
    if rotation:
        command += ['-r', str(rotation)]
    if edge:
        command += ['-Z', str(edge)]
    command += [str(source), '--out', str(destination)]
    done = subprocess.run(command, capture_output=True, timeout=120)
    if done.returncode != 0 or not pathlib.Path(destination).is_file():
        raise PreviewError('PREVIEW_FAILED')


class Previews:
    def __init__(self, cache_dir, source_root, render=None, workers=3):
        self.cache = pathlib.Path(cache_dir)
        self.root = pathlib.Path(source_root)
        self.render = render if render is not None else (sips_render if os.path.exists('/usr/bin/sips') else None)
        self.gate = threading.Semaphore(workers)
        self.locks = {}
        self.guard = threading.Lock()

    def source(self, photo):
        path = self.root / photo['path']
        if not path.is_file() or path.is_symlink() or path.stat().st_size != photo['bytes']:
            raise PreviewError('SOURCE_MISSING_OR_CHANGED')
        return path

    def path(self, photo, kind):
        """(file, content type) of a reading copy; makes it when it is not cached yet."""
        edge, quality = KINDS[kind]
        rotation = photo.get('rotation', 0)
        source = self.source(photo)
        if self.render is None:
            # No converter on this machine: a browser can still show an unrotated JPEG or PNG as it is.
            kind_of = BROWSER_SUFFIXES.get(source.suffix.lower())
            if kind_of and not rotation:
                return source, kind_of
            raise PreviewError('PREVIEW_CONVERTER_UNAVAILABLE')
        name = '%s-r%d-%s.jpg' % (photo['sha256'], rotation, kind)
        target = self.cache / kind / photo['sha256'][:2] / name
        if target.is_file():
            return target, 'image/jpeg'
        with self.guard:
            lock = self.locks.setdefault(name, threading.Lock())
        with lock, self.gate:
            if not target.is_file():
                target.parent.mkdir(parents=True, exist_ok=True)
                temporary = target.with_name('%s.%s.tmp.jpg' % (name, uuid.uuid4().hex))
                try:
                    self.render(source, temporary, edge, quality, rotation)
                    os.replace(temporary, target)
                finally:
                    if temporary.exists():
                        temporary.unlink()
        with self.guard:
            self.locks.pop(name, None)
        return target, 'image/jpeg'

    def clear(self):
        if self.cache.is_dir():
            shutil.rmtree(self.cache)
