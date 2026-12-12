"""Keep the connection guidance bilingual and other locales on the English fallback."""
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2] / 'app/src/main/res'


class MidiHelpCopyTest(unittest.TestCase):
    def strings(self, folder):
        return {item.attrib['name']: ''.join(item.itertext())
                for item in ET.parse(ROOT / folder / 'strings.xml').getroot()}

    def test_status_and_entry_copy(self):
        expected = {
            'values': {
                'midi_status_none': 'No Launchpad',
                'midi_status_permission': 'USB permission needed',
                'midi_status_disconnected': 'Disconnected',
                'midi_status_input': 'Pad signal',
                'midi_status_connected': 'Connected',
                'midi_status_unknown': 'Unknown model',
                'midi_status_reconnect': 'Reconnect',
                'midi_status_choose_model': 'Choose model',
                'midi_status_web_guide': 'Web guide',
                'midi_help_close': 'Close help',
            },
            'values-ko': {
                'midi_status_none': '런치패드 없음',
                'midi_status_permission': 'USB 허락 필요',
                'midi_status_disconnected': '연결 끊김',
                'midi_status_input': '신호 받음',
                'midi_status_connected': '연결됨',
                'midi_status_unknown': '기종 모름',
                'midi_status_reconnect': '다시 연결',
                'midi_status_choose_model': '기종 고르기',
                'midi_status_web_guide': '웹 안내',
                'midi_help_close': '도움말 닫기',
            },
        }
        for folder, entries in expected.items():
            strings = self.strings(folder)
            for key, value in entries.items():
                self.assertEqual(value, strings.get(key), (folder, key))

    def test_other_languages_use_english_guidance(self):
        for folder in ROOT.glob('values-*'):
            if folder.name == 'values-ko' or not (folder / 'strings.xml').exists():
                continue
            for key in self.strings(folder.name):
                self.assertFalse(key.startswith(('midi_status_', 'midi_help_', 'midi_source_')),
                                 (folder.name, key))

    def test_usb_explanations_are_removed(self):
        removed = ('midi_status_none_detail', 'midi_status_permission_detail',
                   'midi_status_unknown_detail', 'midi_status_wait', 'midi_status_wait_long',
                   'midi_status_disconnected_detail', 'midi_status_firmware',
                   'midi_source_auto', 'midi_source_manual', 'midi_usb_virtual_active', 'midi_help_find',
                   'midi_help_find_body', 'midi_help_press', 'midi_help_press_body',
                   'midi_help_chain', 'midi_help_chain_body', 'midi_help_firmware',
                   'midi_help_firmware_body', 'midi_help_firmware_link')
        for folder in ('values', 'values-ko'):
            strings = self.strings(folder)
            for key in removed:
                self.assertFalse(key in strings, (folder, key))

    def test_firmware_card_name_preserves_resource_key(self):
        for folder in [ROOT / 'values', *ROOT.glob('values-*')]:
            if not (folder / 'strings.xml').exists():
                continue
            name = self.strings(folder.name).get('midi_lp_pro_cfw')
            if name is not None:
                self.assertEqual('Launchpad Pro (Launchpad Open)', name, folder.name)


if __name__ == '__main__':
    unittest.main()
