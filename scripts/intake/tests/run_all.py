"""Runs the intake tool's own tests and prints `Ran N tests` to stderr; exits non-zero when anything failed.

  python3 -I -B scripts/intake/tests/run_all.py
"""
import pathlib
import sys
import unittest

HERE = pathlib.Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent), str(HERE)]
sys.dont_write_bytecode = True
MODULES = ('test_manifest', 'test_grouping', 'test_workbench', 'test_upload')


def main():
    suite = unittest.TestSuite(unittest.defaultTestLoader.loadTestsFromName(name) for name in MODULES)
    result = unittest.TextTestRunner(stream=sys.stderr, verbosity=1).run(suite)
    return 0 if result.wasSuccessful() and result.testsRun else 1


if __name__ == '__main__':
    sys.exit(main())
