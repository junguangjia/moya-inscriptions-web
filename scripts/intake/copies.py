"""Upload copies: one compressed, upright JPEG per photo, made once and kept in `<batch>/upload/copies/`.

The source files are opened read-only and checked against the manifest's size and SHA-256 before a copy is made. A
copy is named after the photo's content hash and the recipe that made it, so a changed rotation or recipe never
serves a stale file, and the directory can be deleted at any time.

The recipe (the Owner: 「40M以上都太大了」「做一下压缩，在不影响移动端可察觉的画质」): JPEG at quality 82, the long
edge at most 4,096 px (never enlarged), HEIC, PNG and TIFF converted, and the picture turned upright: the EXIF
orientation and the manifest's manual `rotation` (clockwise, after the EXIF orientation, as the workbench shows it)
are baked into the pixels and the EXIF orientation tag is reset to 1. A copy is a few MB, far under the Catalog
ingest limits (128 MiB, 120 MP, 65,500 px a side).

A manifest `candidate` (a compressed copy the intake agent already made) is used as it is when it is a JPEG with no
EXIF turn and the photo has no manual rotation; otherwise the copy is made from the source.

macOS `sips` does the work, as for the previews. Mirrored EXIF orientations (2, 4, 5, 7) are refused: the workbench
shows them unmirrored too, so nobody has checked how they should look.
"""
import base64
import hashlib
import os
import pathlib
import re
import struct
import subprocess
import tempfile
import uuid

RECIPE = 'v1'
LONG_EDGE = 4096
QUALITY = 82
# The relay's limit for a stored image; far above any copy this recipe makes.
MAX_COPY_BYTES = 40 * 1024 * 1024
MAX_PIXELS = 120_000_000
MAX_EDGE = 65_500
EXIF_TURN = {1: 0, 3: 180, 6: 90, 8: 270}
MIRRORED = {2, 4, 5, 7}
JPEG_SUFFIXES = {'.jpg', '.jpeg'}


class CopyError(RuntimeError):
    """A photo the upload cannot take; `code` is a fixed word."""

    def __init__(self, code):
        super().__init__(code)
        self.code = code


def _exif_orientation_field(data):
    """(offset of the 2-byte IFD0 orientation value, byte order, value) in a JPEG's EXIF, or None."""
    if data[:2] != b'\xff\xd8':
        return None
    at = 2
    while at + 4 <= len(data) and data[at] == 0xFF:
        marker = data[at + 1]
        if marker in (0xD9, 0xDA):
            return None
        length = struct.unpack('>H', data[at + 2:at + 4])[0]
        if marker == 0xE1 and data[at + 4:at + 10] == b'Exif\x00\x00':
            tiff = at + 10
            order = {b'MM': '>', b'II': '<'}.get(data[tiff:tiff + 2])
            if order is None:
                return None
            try:
                ifd = tiff + struct.unpack(order + 'I', data[tiff + 4:tiff + 8])[0]
                count = struct.unpack(order + 'H', data[ifd:ifd + 2])[0]
                for n in range(count):
                    entry = ifd + 2 + 12 * n
                    tag, kind = struct.unpack(order + 'HH', data[entry:entry + 4])
                    if tag == 0x0112 and kind == 3:
                        return entry + 8, order, struct.unpack(order + 'H', data[entry + 8:entry + 10])[0]
            except struct.error:
                return None
            return None
        at += 2 + length
    return None


def exif_orientation(data):
    """The EXIF orientation of JPEG bytes (1 to 8), or None when there is none."""
    found = _exif_orientation_field(data)
    return None if found is None else found[2]


def reset_orientation(path):
    """Set a JPEG's EXIF orientation to 1 in place (same length), when it says anything else."""
    data = bytearray(pathlib.Path(path).read_bytes())
    found = _exif_orientation_field(bytes(data[:1024 * 1024]))
    if found is None or found[2] == 1:
        return
    offset, order, _ = found
    data[offset:offset + 2] = struct.pack(order + 'H', 1)
    pathlib.Path(path).write_bytes(bytes(data))


def file_digests(path):
    """(sha256 hex, md5 base64, bytes) of a file."""
    sha, md5, size = hashlib.sha256(), hashlib.md5(), 0
    with open(path, 'rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            sha.update(chunk)
            md5.update(chunk)
            size += len(chunk)
    return sha.hexdigest(), base64.b64encode(md5.digest()).decode('ascii'), size


class SipsConverter:
    """`sips` on this Mac. probe() reads the stored size and EXIF orientation; render() writes one copy."""

    SIPS = '/usr/bin/sips'

    def available(self):
        return os.path.exists(self.SIPS)

    def _run(self, command):
        done = subprocess.run([self.SIPS] + command, capture_output=True, timeout=300)
        if done.returncode != 0:
            raise CopyError('CONVERSION_FAILED')
        return done.stdout.decode('utf-8', 'replace')

    def probe(self, source):
        text = self._run(['-g', 'pixelWidth', '-g', 'pixelHeight', str(source)])
        width = re.search(r'pixelWidth:\s*(\d+)', text)
        height = re.search(r'pixelHeight:\s*(\d+)', text)
        if not width or not height:
            raise CopyError('CONVERSION_FAILED')
        # sips copies the EXIF orientation into a JPEG it writes, from any format it reads.
        with tempfile.TemporaryDirectory() as folder:
            small = pathlib.Path(folder) / 'probe.jpg'
            self._run(['-s', 'format', 'jpeg', '-Z', '64', str(source), '--out', str(small)])
            orientation = exif_orientation(small.read_bytes()[:256 * 1024])
        return {'width': int(width.group(1)), 'height': int(height.group(1)), 'orientation': orientation or 1}

    def render(self, source, destination, turn, edge, quality):
        command = ['-s', 'format', 'jpeg', '-s', 'formatOptions', str(quality)]
        if turn:
            command += ['-r', str(turn)]
        if edge:
            command += ['-Z', str(edge)]
        self._run(command + [str(source), '--out', str(destination)])


class Copies:
    def __init__(self, batch_dir, source_root, converter=None, edge=LONG_EDGE, quality=QUALITY):
        self.dir = pathlib.Path(batch_dir)
        self.cache = self.dir / 'upload' / 'copies'
        self.root = pathlib.Path(source_root)
        self.converter = converter if converter is not None else SipsConverter()
        self.edge = edge
        self.quality = quality

    def settings(self):
        return {'recipe': RECIPE, 'longEdge': self.edge, 'quality': self.quality}

    def _candidate(self, photo):
        """The candidate file when it can be uploaded as it is, else None."""
        candidate = photo.get('candidate')
        if not candidate or photo.get('rotation', 0):
            return None
        path = self.dir / candidate['path']
        if path.suffix.lower() not in JPEG_SUFFIXES or not path.is_file() or path.is_symlink():
            return None
        if path.stat().st_size != candidate['bytes'] or candidate['bytes'] > MAX_COPY_BYTES:
            return None
        with open(path, 'rb') as stream:
            head = stream.read(256 * 1024)
        if head[:2] != b'\xff\xd8' or (exif_orientation(head) or 1) != 1:
            return None
        if candidate.get('width') and candidate.get('height') and candidate['width'] * candidate['height'] > MAX_PIXELS:
            return None
        return path

    def variant(self, photo):
        """The recipe word that, with the photo's hash, names its image for good."""
        candidate = self._candidate(photo)
        if candidate is not None:
            return 'candidate-' + file_digests(candidate)[0][:16]
        return 'r%d-e%d-q%d-%s' % (photo.get('rotation', 0), self.edge, self.quality, RECIPE)

    def _source(self, photo):
        path = self.root / photo['path']
        if not path.is_file() or path.is_symlink() or path.stat().st_size != photo['bytes']:
            raise CopyError('SOURCE_MISSING_OR_CHANGED')
        return path

    def make(self, photo):
        """The upload copy of one photo: {path, sha256, md5Base64, bytes, variant, made}."""
        variant = self.variant(photo)
        candidate = self._candidate(photo)
        if candidate is not None:
            sha, md5, size = file_digests(candidate)
            return {'path': candidate, 'sha256': sha, 'md5Base64': md5, 'bytes': size, 'variant': variant,
                    'made': False}
        target = self.cache / photo['sha256'][:2] / ('%s-%s.jpg' % (photo['sha256'], variant))
        made = False
        if not target.is_file():
            source = self._source(photo)
            if file_digests(source)[0] != photo['sha256']:
                raise CopyError('SOURCE_MISSING_OR_CHANGED')
            facts = self.converter.probe(source)
            if facts['orientation'] in MIRRORED:
                raise CopyError('MIRRORED_ORIENTATION')
            turn = (EXIF_TURN.get(facts['orientation'], 0) + photo.get('rotation', 0)) % 360
            longest = max(facts['width'], facts['height'])
            edge = self.edge if longest > self.edge else None
            target.parent.mkdir(parents=True, exist_ok=True)
            temporary = target.with_name('%s.%s.tmp.jpg' % (target.stem, uuid.uuid4().hex))
            try:
                self.converter.render(source, temporary, turn, edge, self.quality)
                if not temporary.is_file():
                    raise CopyError('CONVERSION_FAILED')
                reset_orientation(temporary)
                with open(temporary, 'rb') as stream:
                    if stream.read(2) != b'\xff\xd8':
                        raise CopyError('CONVERSION_FAILED')
                os.replace(temporary, target)
                made = True
            finally:
                if temporary.exists():
                    temporary.unlink()
        sha, md5, size = file_digests(target)
        if size > MAX_COPY_BYTES:
            raise CopyError('COPY_TOO_LARGE')
        return {'path': target, 'sha256': sha, 'md5Base64': md5, 'bytes': size, 'variant': variant, 'made': made}
