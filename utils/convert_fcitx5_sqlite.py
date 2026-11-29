#!/usr/bin/env python3

# Run from the directory containing the .txt and .conf.in pairs:
#     python3 /path/to/convert_fcitx5_sqlite.py
# Or pass the .txt filenames for a subset:
#     python3 /path/to/convert_fcitx5_sqlite.py cangjie-large.txt quick-classic.txt wubi-large.txt zhengma.txt
# https://github.com/fcitx/fcitx5-table-extra/tree/master/tables
# The tables are in public domain per their README.
# Outputs: han.sqlite3 and extension-draft.json. Complete the draft before import.
# Generation failures leave both previous outputs alone. Close the database and
# avoid concurrent runs: the two regular output files are replaced separately.

import os
import sys
import re
import json
import glob
import sqlite3
import collections
import stat
from contextlib import closing
from tempfile import TemporaryDirectory


def put_table(database, schema, table):
    length, rows = table['LengthReal'], table['Data']
    assert re.fullmatch('[a-zA-Z0-9_]+', schema) is not None
    columns = len(rows[0])
    assert all(len(row) == columns for row in rows)
    with closing(sqlite3.connect(database)) as con, con, closing(con.cursor()) as cur:
        fields = f'code VARCHAR({length}), text TEXT, weight INT'
        if columns == 4:
            stem_length = max(len(row[3]) for row in rows if row[3] is not None)
            fields += f', stem VARCHAR({stem_length})'
        elif columns != 3:
            raise ValueError(f'Number of columns ({columns}) not supported')
        cur.execute(f'create table {schema}({fields})')
        placeholders = ', '.join(['?'] * columns)
        cur.executemany(f'insert into {schema} values({placeholders})', rows)


fcitx_fields_translate = {
    '组词规则': 'Rule',
    '数据': 'Data',
    '提示': 'Prompt',
    '拼音长度': 'PinyinLength',
    '键码': 'KeyCode',
    '拼音': 'Pinyin',
    '码长': 'Length',
    '构词': 'ConstructPhrase',
}


def parse_fcitx_table(path):
    with open(path, 'rt') as source:
        lines = source.readlines()
    parsed = {}
    section = ''
    for line in lines:
        line = line.strip('\n').replace('\ufeff', '')
        if not line or line.startswith(';'):
            continue
        if line.startswith('[') and line.endswith(']'):
            name = line[1:-1]
            section = fcitx_fields_translate.get(name, name)
            rows = parsed[section] = []
        elif section == 'Data':
            # Only the first space or tab separates the code from the text.
            separator = re.search(r'[ \t]', line)
            if separator is None:
                print('Throwing away row with one column:')
                print(repr(line))
            else:
                rows.append((line[:separator.start()], line[separator.end():]))
        elif section:
            pair = line.split('=')
            assert len(pair) == 2
            rows.append(pair)
        else:
            assert '=' in line, f'{path} has line without "=":\n{line}'
            split = line.index('=')
            name = line[:split]
            parsed[fcitx_fields_translate.get(name, name)] = line[split + 1:]
    return parsed


def used_key_codes(rows):
    return {char for row in rows for char in row[0]}


def clean_fcitx_table(table):
    out = table.copy()
    rows = out['Data']
    key_codes = used_key_codes(rows)
    for field in ('Prompt', 'Pinyin'):
        if out.get(field) in key_codes:
            out['KeyCode'] += out[field]

    marker = out.get('ConstructPhrase')
    if marker in key_codes:
        # Phrase rows provide stems for matching text, not suggestions themselves.
        stems = [(row[1], row[0][1:]) for row in rows if marker in row[0]]
        by_text = dict(stems)
        assert len(stems) == len(by_text), 'ConstructPhrase entries not unique'
        assert all(marker not in stem for stem in by_text.values()), 'ConstructPhrase appearing after starts'
        rows = [(row[0], row[1], by_text.get(row[1])) for row in rows if marker not in row[0]]
        key_codes = used_key_codes(rows)

    # Earlier entries for the same code get higher weights.
    remaining = collections.Counter(row[0] for row in rows)
    for index, row in enumerate(rows):
        code = row[0]
        rows[index] = row[:2] + (remaining[code],) + row[2:]
        remaining[code] -= 1
    out['Data'] = rows
    out['KeyCodeReal'] = key_codes

    out['LengthReal'] = max(len(row[0]) for row in rows)
    return out


def existing_output(path):
    try:
        info = os.lstat(path)
    except FileNotFoundError:
        return None
    if not stat.S_ISREG(info.st_mode) or info.st_nlink != 1:
        raise OSError(f'Refusing to replace a linked or nonregular output: {path}')
    return info


def write_outputs(tables):
    draft_name, database_name = 'extension-draft.json', 'han.sqlite3'
    items = [dict(id=table['FlorisLocale'], hanShapeBasedKeyCode=table['KeyCode']) for table in tables.values()]
    manifest = {'$': 'ime.extension.languagepack', 'items': sorted(items, key=lambda item: item['id'])}
    with TemporaryDirectory(prefix='.fcitx-', dir='.') as staging:
        draft = os.path.join(staging, draft_name)
        database = os.path.join(staging, database_name)
        with open(draft, 'wt') as destination:
            json.dump(manifest, destination, indent=2)
        for schema, table in tables.items():
            put_table(database, schema, table)
        print({schema: table['KeyCode'] for schema, table in tables.items()})

        # This also creates the historical empty database if no tables matched.
        with closing(sqlite3.connect(database)) as con, closing(con.cursor()) as cur:
            for schema in ['zhengmapinyin', 'zhengmalarge', 'wubilarge', 'wubi98', 'cangjie5', 'stroke5']:
                if schema in tables:
                    cur.execute(f'select * from {schema} order by length(code) desc')
                    print(cur.fetchmany(10))

        existing_output(database_name)
        previous_draft = existing_output(draft_name)
        if any(os.path.lexists(database_name + suffix) for suffix in ('-journal', '-wal', '-shm')):
            raise OSError(f'Refusing to replace a database with SQLite sidecar files: {database_name}')
        if previous_draft is not None:
            if not os.access(draft_name, os.W_OK):
                raise PermissionError(f'Cannot write the existing draft: {draft_name}')
            os.chmod(draft, stat.S_IMODE(previous_draft.st_mode))

        os.replace(database, database_name)
        os.replace(draft, draft_name)


# Loading
tables = dict()
file_list = sys.argv[1:] if len(sys.argv) > 1 else glob.glob('[a-z]*.txt')
assert all(x.endswith('.txt') for x in file_list)
for x in file_list:
    print(f'Processing {x}...')
    schema = x[:-4].replace('-', '').replace('_', '')
    tables[schema] = parse_fcitx_table(x)
    conf = parse_fcitx_table(x[:-4] + '.conf.in')
    conf = {k: {x[0]: x[1] for x in v} for k, v in conf.items()}
    tables[schema]['FlorisLocale'] = f"{conf['InputMethod']['LangCode']}_{schema}"

if 'easylarge' in tables:
    tables['easylarge']['KeyCode'] += '|'

# Cleaning
for schema, table in tables.items():
    print(f'Cleaning {schema}, with {len(table["Data"])} items...', end='')
    tables[schema] = clean_fcitx_table(table)
    print(f' Done, with {len(tables[schema]["Data"])} items.')

# Analysis
for schema, table in tables.items():
    print(f'Analyzing {schema}... LengthReal = {table["LengthReal"]}')
    for field in ('Prompt', 'Pinyin', 'ConstructPhrase'):
        if field in table:
            count = sum(table[field] in row[0] for row in table['Data'])
            if count:
                print(f'There are {count}/{len(table["Data"])} with {field}={table[field]}')
    keycode, keycode_real = set(table['KeyCode']), table['KeyCodeReal']
    if keycode != keycode_real:
        print('KeyCode mismatch:')
        print('Claimed not used: ' + ''.join(sorted(keycode - keycode_real)))
        print('Exists unclaimed: ' + ''.join(sorted(keycode_real - keycode)))

write_outputs(tables)
