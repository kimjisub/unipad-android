"""The pack recorder must address pads as keySound does and refuse rounds the recorder cannot hold."""
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import run_pack_output as pack_output


def case(name='a', chain=1, x=1, y=1, hold_ms=40, window_s=2., gap_s=1.25):
    return dict(name=name, chain=chain, x=x, y=y, hold_ms=hold_ms, window_s=window_s, gap_s=gap_s)


class PackOutputTest(unittest.TestCase):
    def archive(self, folder, info):
        path = Path(folder)/'pack.zip'
        with zipfile.ZipFile(path, 'w') as pack:
            pack.writestr('Wrapped Pack/info', info)
            pack.writestr('Wrapped Pack/keySound', '1 1 1 a.wav\n')
        return path

    def test_grid_is_read_from_a_wrapped_info(self):
        with tempfile.TemporaryDirectory() as folder:
            self.assertEqual(pack_output.pack_grid(self.archive(folder, 'title=t\nbuttonX=4\nbuttonY=3\n')), (4, 3))

    def test_pads_are_row_major_over_the_pack_columns(self):
        cases = pack_output.screen_cases([case('first', x=1, y=1), case('second', x=2, y=1, chain=2)], (4, 3))
        self.assertEqual([c['command']['pads'] for c in cases], [[0], [3]])
        self.assertEqual(cases[1]['command']['chain'], 2)
        self.assertEqual({c['rule'] for c in cases}, {'pack'})

    def test_pads_outside_the_pack_are_refused(self):
        with self.assertRaises(ValueError):
            pack_output.screen_cases([case(x=5, y=1)], (4, 3))

    def test_duplicate_or_unsafe_names_are_refused(self):
        for cases in ([case('same'), case('same')], [case('../escape')]):
            with self.assertRaises(ValueError):
                pack_output.screen_cases(cases, (8, 8))

    def test_the_stream_name_is_reserved(self):
        with self.assertRaises(ValueError):
            pack_output.screen_cases([case('stream')], (8, 8))

    def test_a_gap_shorter_than_the_rest_of_the_window_is_refused(self):
        with self.assertRaises(ValueError):
            pack_output.screen_cases([case(hold_ms=40, window_s=11., gap_s=1.)], (8, 8))
        # 11 s window, 0.75 s before the press, 0.04 s held: 10.21 s of quiet is enough.
        self.assertEqual(len(pack_output.screen_cases([case(hold_ms=40, window_s=11., gap_s=10.21)], (8, 8))), 1)

    def test_a_window_ending_before_the_release_is_refused(self):
        with self.assertRaises(ValueError):
            pack_output.screen_cases([case(hold_ms=22000, window_s=20., gap_s=1.)], (8, 8))

    def test_holds_beyond_the_screen_limit_are_refused(self):
        with self.assertRaises(ValueError):
            pack_output.screen_cases([case(hold_ms=30001, window_s=40., gap_s=10.)], (8, 8))

    def test_info_keys_and_values_are_trimmed_after_a_byte_order_mark(self):
        with tempfile.TemporaryDirectory() as folder:
            self.assertEqual(pack_output.pack_grid(self.archive(folder, '\ufefftitle=t\nbuttonX = 4\r\nbuttonY=3 \n')), (4, 3))

    def test_sound_load_failures_fail_the_round(self):
        event = lambda failures: {'event': {'sound_load': {'used': 3, 'loaded': 3 - len(failures), 'failures': failures}}}
        self.assertEqual(pack_output.sound_load_result([event(['08.mp3:DECODE'])], '')['status'], 'failed')
        self.assertEqual(pack_output.sound_load_result([event([])], '')['status'], 'passed')
        self.assertEqual(pack_output.sound_load_result([], 'java.lang.IllegalStateException: '
                                                       + pack_output.NO_SOUND_LOADED + ': {}')['status'], 'failed')
        self.assertEqual(pack_output.sound_load_result([], '')['status'], 'environment_unconfirmed')

    def test_rounds_longer_than_the_recorder_holds_are_refused(self):
        long_hold = [case(f'loop{i}', hold_ms=22000, window_s=24.6, gap_s=2.1) for i in range(3)]
        pack_output.screen_cases(long_hold, (8, 8))
        with self.assertRaises(ValueError):
            pack_output.planned_seconds(long_hold)
        self.assertLessEqual(pack_output.planned_seconds(long_hold[:2]), pack_output.RECORDER_LIMIT_S)


if __name__ == '__main__':
    unittest.main()
