"""SELinux labels of one app's data folder on a rooted device, for the checks that push the test pack.

Behaves as the Android 17 emulator did on 2026-12-10: folders made with `mkdir` take the app's
label, a pushed file can keep an earlier install's categories (`pushed_label`), toybox
`restorecon` without -D leaves app data alone, and `chcon` sets what it is given unless
`chcon_ignored` says it does not.
"""
from __future__ import annotations

APP_LABEL = 'u:object_r:app_data_file:s0:c238,c256,c512,c768'
EARLIER_INSTALL_LABEL = 'u:object_r:app_data_file:s0:c236,c256,c512,c768'


class AppDataLabels:
    def __init__(self, package, label=APP_LABEL, pushed_label=None, chcon_ignored=()):
        self.base = f'/data/user/0/{package}'
        self.label, self.pushed_label = label, pushed_label or label
        self.chcon_ignored = set(chcon_ignored)
        self.paths = {self.base: label}

    def push(self, remote):
        self.paths[remote] = self.pushed_label

    def under(self, path, recursive):
        return [p for p in self.paths if p == path or (recursive and p.startswith(path + '/'))]

    def listing(self, paths):
        return '\n'.join(f'{self.paths[p]} {p}' for p in paths if p in self.paths)

    def shell(self, args):
        """The answer to a label or folder command, or None when `args` is not one."""
        args = [str(a) for a in args]
        if args[:2] == ['mkdir', '-p']:
            parts = args[2].removeprefix(self.base + '/').split('/')
            for end in range(1, len(parts) + 1):
                self.paths.setdefault('/'.join([self.base] + parts[:end]), self.label)
            return ''
        if args[0] == 'restorecon':
            return ''
        if args[0] == 'chcon':
            recursive = args[1] == '-R'
            label, target = args[-2], args[-1]
            for path in self.under(target, recursive):
                if path not in self.chcon_ignored:
                    self.paths[path] = label
            return ''
        if args[:2] == ['ls', '-dZ']:
            return self.listing(args[2:])
        if args[0] == 'find' and args[2:] == ['-exec', 'ls', '-dZ', '{}', '+']:
            return self.listing(sorted(self.under(args[1], True)))
        return None
