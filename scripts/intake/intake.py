#!/usr/bin/env python3
"""Catalog photo intake: check, review and export one batch directory.

  python3 scripts/intake/intake.py validate <batch> [--skip-hashes]
  python3 scripts/intake/intake.py review   <batch> [--port N] [--read-only]
  python3 scripts/intake/intake.py export   <batch> [--output FILE]
  python3 scripts/intake/intake.py upload   <batch> [--objects K,K | --sample N] [--execute] [--endpoint URL]
                                            [--environment development|production] [--owner-approved-production]

A batch directory holds `manifest.json` (written by the agent for that round). `review` opens the workbench on this
machine only; the Owner's corrections go to `<batch>/state/`. `export` prints the manifest with those corrections
applied. `upload` takes that export into the Catalog through Admin MCP (dry-run unless `--execute`). See README.md
next to this file.
"""
import argparse
import json
import pathlib
import sys

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))

import grouping  # noqa: E402
import manifest as manifest_format  # noqa: E402
import upload as upload_command  # noqa: E402
import workbench  # noqa: E402

DEFAULT_PORT = 54126


def _say(text):
    sys.stderr.write(text + '\n')
    sys.stderr.flush()


def _problems(problems):
    for line in problems[:50]:
        _say('  - ' + line)
    if len(problems) > 50:
        _say('  … and %d more' % (len(problems) - 50))


def validate(args):
    try:
        loaded = manifest_format.load(args.batch)
    except manifest_format.ManifestError as error:
        _say('The manifest is not usable (%d problem(s)):' % len(error.problems))
        _problems(error.problems)
        return 1
    problems = manifest_format.check_files(
        args.batch, loaded, hashes=not args.skip_hashes,
        progress=lambda done, total: _say('checking files %d / %d' % (done, total)) if sys.stderr.isatty() else None)
    if problems:
        _say('The manifest is well formed, but %d file problem(s) were found:' % len(problems))
        _problems(problems)
        return 1
    print(json.dumps({'status': 'OK', 'photos': len(loaded['photos']), 'objects': len(loaded['objects']),
                      'relations': len(loaded.get('relations', [])), 'hashesChecked': not args.skip_hashes},
                     ensure_ascii=False))
    return 0


def review(args):
    try:
        server = workbench.serve(args.batch, port=args.port, read_only=args.read_only)
    except manifest_format.ManifestError as error:
        _say('The manifest is not usable (%d problem(s)):' % len(error.problems))
        _problems(error.problems)
        return 1
    except OSError as error:
        _say('Could not start on port %d: %s. Choose another with --port.' % (args.port, error))
        return 1
    print(json.dumps({'status': 'READY', 'url': 'http://127.0.0.1:%d/' % server.server_port,
                      'batch': server.batch.manifest['batch']['id'], 'readOnly': args.read_only}, ensure_ascii=False),
          flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


def export(args):
    try:
        result = workbench.Batch(args.batch, read_only=True).exported()
    except manifest_format.ManifestError as error:
        _say('The manifest is not usable (%d problem(s)):' % len(error.problems))
        _problems(error.problems)
        return 1
    except grouping.GroupingError as error:
        _say('The saved corrections cannot be applied: %s' % error)
        return 1
    text = json.dumps(result, ensure_ascii=False, indent=1) + '\n'
    if args.output:
        pathlib.Path(args.output).write_text(text, encoding='utf-8')
        _say('wrote %s' % args.output)
    else:
        sys.stdout.write(text)
    return 0


def upload(args):
    code, result = upload_command.run(args, _say)
    status = result.get('status')
    if status == 'REFUSED' and result.get('refusals'):
        _say('Refused before any write (%d):' % len(result['refusals']))
        _problems(result['refusals'])
    elif status == 'AWAITING_OWNER':
        _say('The Owner must confirm run %s (%s, %s targets) on the Admin page %s before %s; then run the same '
             'command again.' % (result.get('runId'), result.get('op'), result.get('targets'),
                                 result.get('adminPage'), result.get('expiresAt')))
    elif status in ('FAILED', 'REFUSED'):
        _say(result.get('message', status))
    print(json.dumps(result, ensure_ascii=False, indent=1))
    return code


def main(argv=None):
    parser = argparse.ArgumentParser(prog='intake.py', description='Catalog photo intake: one batch directory.')
    commands = parser.add_subparsers(dest='command', required=True)
    one = commands.add_parser('validate', help='check manifest.json and the files it names')
    one.add_argument('batch')
    one.add_argument('--skip-hashes', action='store_true', help='check that files exist and their size, not content')
    one.set_defaults(run=validate)
    two = commands.add_parser('review', help='open the review workbench on this machine')
    two.add_argument('batch')
    two.add_argument('--port', type=int, default=DEFAULT_PORT)
    two.add_argument('--read-only', action='store_true', help='look and preview changes, save nothing')
    two.set_defaults(run=review)
    three = commands.add_parser('export', help='print the manifest with the saved corrections applied')
    three.add_argument('batch')
    three.add_argument('--output')
    three.set_defaults(run=export)
    four = commands.add_parser('upload', help='take the reviewed export into the Catalog (dry-run unless --execute)')
    four.add_argument('batch')
    four.add_argument('--reviewed', help='an export file `export --output` wrote, instead of exporting now')
    four.add_argument('--objects', help='only these object keys, comma-separated (their wholes come along)')
    four.add_argument('--sample', type=int, help='only N objects, picked the same way every time')
    four.add_argument('--execute', action='store_true', help='write; without it nothing leaves this machine')
    four.add_argument('--endpoint', help='the Admin MCP URL (or %s); default: the local Admin'
                      % upload_command.ENV_ENDPOINT)
    four.add_argument('--environment', choices=('development', 'production'), default='development')
    four.add_argument('--owner-approved-production', action='store_true',
                      help='the Owner approved this upload to Production')
    four.add_argument('--key-file', help='a file (chmod 600) holding the MCP key, instead of %s'
                      % upload_command.ENV_KEY)
    four.set_defaults(run=upload)
    args = parser.parse_args(argv)
    return args.run(args)


if __name__ == '__main__':
    sys.exit(main())
