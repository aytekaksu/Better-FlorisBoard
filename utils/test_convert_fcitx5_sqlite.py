import os
import sqlite3
import subprocess
import sys
import tempfile
import unittest
from contextlib import closing
from pathlib import Path


CONVERTER = Path(__file__).with_name('convert_fcitx5_sqlite.py').resolve()
PLAIN = 'KeyCode=a\n[Data]\na fixture\n'


def write_input(directory, filename, table):
    path = directory / filename
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(table, encoding='ascii')
    path.with_suffix('.conf.in').write_text('[InputMethod]\nLangCode=zh_CN\n', encoding='ascii')


class ConverterPublicationTest(unittest.TestCase):
    def test_failed_conversion_leaves_previous_outputs_unchanged(self):
        cases = (
            ('sub/path.txt', PLAIN, r'AssertionError'),
            ('unmatched.txt', 'ConstructPhrase=^\n' + PLAIN + '^x unmatched\n', r'ValueError: max\(\)'),
            ('select.txt', PLAIN, r'sqlite3\.OperationalError: near "select"'),
        )
        for filename, table, error in cases:
            with self.subTest(filename=filename), tempfile.TemporaryDirectory() as temporary:
                directory = Path(temporary)
                write_input(directory, 'first.txt', PLAIN)
                write_input(directory, filename, table)
                database = directory / 'han.sqlite3'
                with closing(sqlite3.connect(database)) as connection, connection:
                    connection.execute('CREATE TABLE previous(code TEXT, text TEXT, weight INT)')
                    connection.execute("INSERT INTO previous VALUES ('a', 'previous', 1)")
                draft = directory / 'extension-draft.json'
                draft.write_text(
                    '{"$":"ime.extension.languagepack","items":[{"id":"zh_CN_previous","hanShapeBasedKeyCode":"a"}]}',
                    encoding='ascii',
                )
                before = {path: path.read_bytes() for path in (database, draft)}
                filenames = set(directory.iterdir())
                result = subprocess.run(
                    [sys.executable, '-B', str(CONVERTER), 'first.txt', filename],
                    cwd=directory,
                    env={**os.environ, 'PYTHONOPTIMIZE': '0'},
                    capture_output=True,
                    text=True,
                    check=False,
                )
                self.assertEqual(result.returncode, 1, result.stderr)
                self.assertRegex(result.stderr, error)
                self.assertEqual([path.name for path, data in before.items() if path.read_bytes() != data], [])
                self.assertEqual(set(directory.iterdir()), filenames)


if __name__ == '__main__':
    unittest.main()
