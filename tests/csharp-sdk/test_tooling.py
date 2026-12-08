"""Offline tests for packaged generators and their failure boundaries (stdlib only)."""
import contextlib
import importlib.util
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

ROOT = Path(__file__).resolve().parents[2]


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


GENERATOR = load('csharp_generator', ROOT / 'skills/csharp-sdk/scripts/create-app.py')
PACKAGER = load('csharp_packager', ROOT / 'scripts/package-sdk-plugin.py')
PACKAGER.configure('ditto-dotnet')


class CSharpToolingTests(unittest.TestCase):
    def test_latest_stable_selection_is_numeric_and_v5_only(self):
        data = {'versions': ['4.14.7', '5.2.0', '5.10.0', '5.11.0-preview.1', '6.0.0', '5.9.0']}
        with patch.object(GENERATOR.urllib.request, 'urlopen', return_value=io.BytesIO(json.dumps(data).encode())):
            self.assertEqual(GENERATOR.resolve_version(), '5.10.0')

    def test_no_stable_release_is_an_error(self):
        with patch.object(GENERATOR.urllib.request, 'urlopen', return_value=io.BytesIO(b'{"versions":["6.0.0","5.2.0-rc.1"]}')):
            with self.assertRaises(ValueError): GENERATOR.resolve_version()

    def test_generator_preserves_existing_content_and_rejects_wrong_framework(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'existing'
            path.write_text('customer file')
            for arguments in ([str(path)], [str(path), '--framework', 'net48']):
                with patch.object(sys, 'argv', ['create-app.py', 'console'] + arguments), contextlib.redirect_stderr(io.StringIO()):
                    with self.assertRaises(SystemExit) as error: GENERATOR.main()
                    self.assertEqual(error.exception.code, 2)
                self.assertEqual(path.read_text(), 'customer file')

    def test_generator_rejects_reserved_csharp_keywords(self):
        with tempfile.TemporaryDirectory() as directory:
            for name in ('class', 'namespace', 'while'):
                target = Path(directory) / name
                argv = ['create-app.py', 'console', str(target), '--name', name, '--sdk-version', '5.2.0']
                with self.subTest(name=name), patch.object(sys, 'argv', argv), \
                        contextlib.redirect_stderr(io.StringIO()) as stderr:
                    with self.assertRaises(SystemExit) as error: GENERATOR.main()
                    self.assertEqual(error.exception.code, 2)
                    self.assertIn('reserved C# keyword', stderr.getvalue())
                    self.assertFalse(target.exists())

    def test_common_sources_are_synchronized(self):
        subprocess.run([sys.executable, str(ROOT / 'tests/csharp-sdk/scripts/sync-starters.py'), '--check'], check=True)

    def test_maui_framework_follows_the_active_sdk(self):
        for version, expected in (('11.0.100', 'net11.0'), ('10.0.102', 'net10.0'), ('12.0.100', 'net11.0')):
            completed = subprocess.CompletedProcess([], 0, stdout=version + '\n')
            with patch.object(GENERATOR.subprocess, 'run', return_value=completed):
                self.assertEqual(GENERATOR.maui_framework_for_active_sdk(), expected)
        with patch.object(GENERATOR.subprocess, 'run', side_effect=OSError('no dotnet')):
            self.assertEqual(GENERATOR.maui_framework_for_active_sdk(), 'net10.0')

    def test_framework_options_are_checked_per_starter(self):
        with tempfile.TemporaryDirectory() as directory:
            for kind, framework in (('console', 'net11.0'), ('maui', 'net48'), ('winforms', 'net11.0')):
                argv = ['create-app.py', kind, str(Path(directory) / 'app'), '--framework', framework, '--sdk-version', '5.2.0']
                with patch.object(sys, 'argv', argv), contextlib.redirect_stderr(io.StringIO()):
                    with self.assertRaises(SystemExit) as error: GENERATOR.main()
                self.assertEqual(error.exception.code, 2)

    def test_published_csharp_blocks_match_executed_snippets(self):
        subprocess.run([sys.executable, str(ROOT / 'tests/csharp-sdk/scripts/verify-snippets.py')], check=True)

    def test_generator_enforces_release_note_version_floors(self):
        with tempfile.TemporaryDirectory() as directory:
            for arguments in (['maui', '--sdk-version', '5.1.0'],
                              ['winforms', '--sdk-version', '5.0.0'],
                              ['winforms', '--sdk-version', '5.0.0', '--framework', 'net481']):
                target = str(Path(directory) / 'app')
                argv = ['create-app.py', arguments[0], target] + arguments[1:]
                with patch.object(sys, 'argv', argv), patch.object(GENERATOR.shutil, 'which', return_value='dotnet'), \
                        contextlib.redirect_stderr(io.StringIO()) as stderr:
                    with self.assertRaises(SystemExit) as error: GENERATOR.main()
                self.assertEqual(error.exception.code, 2)
                self.assertIn('too old for this starter', stderr.getvalue())
                self.assertFalse(Path(target).exists())

    def test_packages_are_scoped_and_include_hidden_template_metadata(self):
        with tempfile.TemporaryDirectory() as directory, contextlib.redirect_stdout(io.StringIO()):
            output = Path(directory) / 'packages'
            PACKAGER.sync(check=True)
            PACKAGER.build(output)
            archives = list(output.glob('*.zip'))
            self.assertEqual(len(archives), 5)
            for path in archives:
                with self.subTest(archive=path.name), zipfile.ZipFile(path) as archive:
                    names = archive.namelist()
                    skills = [name for name in names if name.endswith('/SKILL.md')]
                    self.assertEqual(len(skills), 1)
                    prefix = skills[0][:-len('SKILL.md')]
                    self.assertTrue(prefix.endswith('csharp-sdk/'))
                    for kind in ('console', 'winforms', 'maui', 'uno', 'avalonia'):
                        template = prefix + 'assets/templates/' + kind + '/'
                        config = json.loads(archive.read(template + '.template.config/template.json'))
                        self.assertEqual(config['shortName'], 'ditto-' + kind)
                        self.assertEqual(config['sources'][0]['rename']['DittoTasks.csproj.in'], 'DittoTasks.csproj')
                        self.assertIn(template + 'DittoTasks.csproj.in', names)
                        self.assertNotIn(template + 'DittoTasks.csproj', names)
                        common = 'assets/templates/' + kind + '/Common/TaskStore.cs'
                        self.assertEqual(archive.read(prefix + common), (ROOT / 'skills/csharp-sdk' / common).read_bytes())
                    self.assertIn(prefix + 'scripts/create-app.py', names)
                    self.assertFalse(any(set(Path(name).parts) & {'.env', 'obj', 'bin', 'tests', '__pycache__'} for name in names))


if __name__ == '__main__':
    unittest.main()
