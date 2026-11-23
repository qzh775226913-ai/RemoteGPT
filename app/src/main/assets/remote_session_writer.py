"""Identify a Codex data source and its live managed writers on Linux."""
import fcntl
import os
import re
from pathlib import Path
from uuid import uuid4

PROC = Path('/proc')
THREAD_ID = re.compile(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}')
FOLDER_ID = re.compile(r'[0-9a-f]{24}')


def read_identity(path):
    try:
        value = path.read_text()
        return value if re.fullmatch(r'[0-9a-f]{32}', value) else ''
    except (OSError, ValueError):
        return ''


def write_atomically(path, text):
    temporary = path.with_name(path.name + '.' + uuid4().hex)
    try:
        temporary.write_text(text)
        temporary.replace(path)
    finally:
        temporary.unlink(missing_ok=True)


def source_identity(root, launch_key):
    path = root / ('source-' + launch_key + '.id')
    try:
        with path.with_suffix('.lock').open('a') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            identity = read_identity(path)
            if not identity:
                identity = uuid4().hex
                write_atomically(path, identity)
            return identity
    except OSError:
        return ''


def launch_directory():
    return Path(os.environ.get('CODEX_HOME') or (Path.home() / '.codex')).resolve()


def arguments(process):
    return (process / 'cmdline').read_bytes().rstrip(b'\0').split(b'\0')


def parent(process):
    return int((process / 'stat').read_text().rsplit(')', 1)[1].split()[1])


def data_directory(process):
    env = dict(entry.split(b'=', 1) for entry in (process / 'environ').read_bytes().split(b'\0')
               if entry.startswith((b'CODEX_HOME=', b'HOME=')))
    if b'CODEX_HOME' in env:
        path = Path(os.fsdecode(env[b'CODEX_HOME']))
        if not path.is_absolute():
            path = (process / 'cwd').readlink() / path
        return path.resolve()
    return (Path(os.fsdecode(env[b'HOME'])) / '.codex').resolve()


def daemon_backend(folder, plain_program):
    try:
        daemon = PROC / str(int((folder / 'daemon.pid').read_text()))
        server = PROC / str(int((folder / 'server.pid').read_text()))
        command = arguments(daemon)
        position = command.index(b'--daemon')
        if (command[position + 1] != os.fsencode(folder)
                or not plain_program(os.fsdecode(command[position + 2]))
                or parent(server) != int(daemon.name) or not (folder / 'socket').is_socket()):
            return None
        pending = [server]
        matches = []
        for _ in range(48):
            if not pending:
                return matches[0] if len(matches) == 1 else None
            process = pending.pop()
            if process.stat().st_uid != os.geteuid():
                continue
            if arguments(process)[1:] == [b'app-server']:
                matches.append((int(process.name), data_directory(process)))
                continue
            children = (process / 'task' / process.name / 'children').read_text().split()
            pending.extend(PROC / child for child in children)
    except (OSError, ValueError, IndexError, KeyError):
        pass
    return None


def lock_owner(directory, thread):
    try:
        lock = (directory / 'thread-writer-locks' / (thread + '.lock')).stat()
        key = (os.major(lock.st_dev), os.minor(lock.st_dev), lock.st_ino)
        with (PROC / 'locks').open() as locks:
            for line in locks:
                fields = line.split()
                if len(fields) < 6 or fields[1:4] != ['FLOCK', 'ADVISORY', 'WRITE']:
                    continue
                major, minor, inode = fields[5].split(':')
                if (int(major, 16), int(minor, 16), int(inode)) == key:
                    return int(fields[4])
    except (OSError, ValueError):
        pass
    return None


def managed_writers(root, directory, plain_program):
    writers = {}
    try:
        for folder in sorted(root.iterdir()):
            if not FOLDER_ID.fullmatch(folder.name):
                continue
            candidate = daemon_backend(folder, plain_program)
            if candidate is not None and candidate[1] == directory:
                writers[candidate[0]] = folder
    except OSError:
        pass
    return writers


def writer_folder(writers, directory, thread):
    if not isinstance(thread, str) or not THREAD_ID.fullmatch(thread):
        return None
    return writers.get(lock_owner(directory, thread))


def select_managed_source(root, shared, directory, thread, prior, defaults, plain_program):
    writers = managed_writers(root, directory, plain_program)
    live_paths = writers.values()
    default = next((path for path in (*defaults, *live_paths) if path in live_paths), shared)
    selected = writer_folder(writers, directory, thread) or (prior if prior in live_paths else default)
    return selected, selected == default
