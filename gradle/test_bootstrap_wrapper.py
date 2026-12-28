"""Exercise the wrapper property boundary without reading caches or launching Gradle."""
import os
from pathlib import Path
import runpy
import unittest
from unittest.mock import patch

WRAPPER = Path(os.environ.get('WRAPPER_UNDER_TEST', Path(__file__).with_name('bootstrap-wrapper.py')))
BOOTSTRAP = runpy.run_path(str(WRAPPER))
CANONICAL = (WRAPPER.parent / 'wrapper/gradle-wrapper.properties').read_text(encoding='ascii')


class WrapperPropertiesTest(unittest.TestCase):
    def test_repo_properties_and_crlf_are_unambiguous(self):
        parse = BOOTSTRAP['pinned_version']
        self.assertEqual('8.8', parse(CANONICAL))
        self.assertEqual('8.8', parse(CANONICAL.replace('\n', '\r\n')))
        self.assertEqual('8.8', parse('# Gradle Wrapper\n' + CANONICAL.replace('https\\://', 'https://')))

    def test_duplicate_and_java_alternatives_are_refused(self):
        pin = BOOTSTRAP['DISTRIBUTIONS']['8.8']
        tails = (
            f'distributionSha256Sum={pin}\n',
            'distributionUrl=https://example.invalid/other.zip\n',
            ' distributionUrl=https://example.invalid/other.zip\n',
            'distributionUrl:https://example.invalid/other.zip\n',
            'distributionUrl https://example.invalid/other.zip\n',
            'distribution\\u0055rl=https://example.invalid/other.zip\n',
            'distributionU\\\n rl=https://example.invalid/other.zip\n',
            'arbitrary=with trailing space \n',
        )
        for trailing in tails:
            with self.subTest(trailing=trailing), self.assertRaises(RuntimeError):
                BOOTSTRAP['pinned_version'](CANONICAL + trailing)

    def test_version_checksum_mismatch_and_missing_sha_fail_before_network(self):
        changed = CANONICAL.replace('gradle-8.8-bin.zip', 'gradle-8.5-bin.zip')
        omitted = '\n'.join(line for line in CANONICAL.splitlines() if not line.startswith('distributionSha256Sum='))
        for props in (changed, omitted):
            with patch.object(Path, 'read_bytes', return_value=props.encode('ascii')), \
                 patch('urllib.request.urlopen') as network, self.assertRaises(RuntimeError):
                try:
                    BOOTSTRAP['main']()
                finally:
                    network.assert_not_called()


if __name__ == '__main__':
    unittest.main()
