"""Stop a runner script the way a killed agent run or lost session (SIGKILL) or a time limit (SIGTERM) does."""
import contextlib
import os
from pathlib import Path
import signal
import subprocess
import time


def kill_once_started(command, cwd, env, marker, timeout=30, sig=signal.SIGKILL, group=True):
    """Start `command`, wait until its fake test step creates `marker` in `cwd`, then send `sig` to its process group.

    SIGKILL leaves no exit handler; SIGTERM reaches the script and its Gradle together, as `timeout` sends it.
    With `group=False` only the script itself gets `sig`, as from `kill <pid>`; its children keep running.
    """
    with subprocess.Popen(command, cwd=cwd, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                          start_new_session=True) as runner:
        try:
            deadline = time.monotonic() + timeout
            while not (Path(cwd) / marker).exists():
                if runner.poll() is not None or time.monotonic() > deadline:
                    raise AssertionError(f"runner never reached its test step (exit {runner.returncode})")
                time.sleep(0.05)
        finally:
            with contextlib.suppress(ProcessLookupError):
                if group:
                    os.killpg(runner.pid, sig)
                else:
                    os.kill(runner.pid, sig)
            runner.wait()
    return runner.returncode
