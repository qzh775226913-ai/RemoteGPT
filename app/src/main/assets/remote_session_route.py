"""Resolve compatible hosted sessions before attaching an SSH route."""
import hashlib
import json
import os
import re
import shlex
import shutil
from pathlib import Path
from uuid import uuid4
from remote_session_writer import (PROC, launch_directory, managed_writers, read_identity,
                                   select_managed_source, source_identity, write_atomically, writer_folder)


def live_daemon(folder):
    """Check an existing daemon without attaching and evicting its phone peer."""
    try:
        pid = int((folder / 'daemon.pid').read_text())
        os.kill(pid, 0)
        return (folder / 'socket').exists()
    except (OSError, ValueError):
        return False


def plain_program(command):
    match = re.fullmatch(r"""[ \t]*(codex|/[\w./+-]+|'[^'\r\n]+'|"[^"\\$`\r\n]+")[ \t]+app-server[ \t]*""", command)
    if not match:
        return ''
    program = match[1]
    if program.startswith(("'", '"')):
        program = program[1:-1]
    if program != 'codex' and not (program.startswith('/') and Path(program).name == 'codex'):
        return ''
    return program


def launch_identity(command):
    """Identify plain Codex launches while keeping custom shell commands exact."""
    program = plain_program(command)
    executable = shutil.which(program)
    if not executable:
        return '', [command]
    resolved = os.path.realpath(executable)
    aliases = [command]
    on_path = shutil.which('codex')
    if on_path and os.path.realpath(on_path) == resolved:
        aliases.insert(0, 'codex app-server')
        aliases.append(shlex.quote(os.path.abspath(on_path)) + ' app-server')
    if Path(resolved).name == 'codex':
        aliases.append(shlex.quote(resolved) + ' app-server')
    return resolved, list(dict.fromkeys(aliases))


def attachment_identity(folder, launch_key):
    return read_identity(folder / ('route-' + launch_key + '.id'))


def announce_attachment(folder, launch_key, remember):
    # The caller holds launch.lock, including when attaching to a legacy daemon.
    identity = attachment_identity(folder, launch_key)
    if not identity:
        try:
            path = folder / ('route-' + launch_key + '.id')
            identity = uuid4().hex
            write_atomically(path, identity)
        except OSError:
            identity = ''
    attachment = dict(folder=folder.name, identity=identity)
    if identity and remember:
        try:
            write_atomically(folder.parent / ('route-' + launch_key + '.json'), json.dumps(attachment))
        except OSError:
            pass  # The current connection can still hand off using its folder identity.
    attachment['source'] = source_identity(folder.parent, launch_key)
    return dict(method='remote/attached', params=attachment)


def verified_folder(root, launch_key, route):
    if not isinstance(route, dict):
        return None
    name, identity = route.get('folder', ''), route.get('identity', '')
    if isinstance(name, str) and re.fullmatch(r'[0-9a-f]{24}', name) and identity:
        folder = root / name
        if attachment_identity(folder, launch_key) == identity and live_daemon(folder):
            return folder
    return None


def alternate_writer(folder, thread):
    directory = launch_directory()
    root = Path.home() / '.remote-gpt'
    writers = managed_writers(root, directory, plain_program)
    current = root / folder
    owner = writer_folder(writers, directory, thread)
    return current in writers.values() and owner is not None and owner != current


def select_session(identity_argument, command):
    root = Path.home() / '.remote-gpt'
    def folder(key, launch):
        return root / hashlib.sha256((key + '\0' + launch).encode()).hexdigest()[:24]

    try:
        request = json.loads(identity_argument)
    except (json.JSONDecodeError, TypeError):
        request = None
    announce = isinstance(request, dict)
    identities = request.get('identities') if announce else request
    if not isinstance(identities, list):
        identities = [] if announce else [identity_argument]
    executable, aliases = launch_identity(command)
    legacy = folder('shared-v3', executable) if executable else folder('shared-v2', command)
    directory = launch_directory() if announce and executable else None
    shared = folder('codex-data-v1', str(directory)) if directory is not None else legacy
    prior = remembered = None
    if announce:
        prior = verified_folder(root, shared.name, request)
        try:
            entry = json.loads((root / ('route-' + shared.name + '.json')).read_text())
            remembered = verified_folder(root, shared.name, entry)
        except (OSError, ValueError):
            pass
    # Retain live profile-keyed hosts and older exact-command hosts during upgrades.
    keys = [key for key in identities if isinstance(key, str) and key] + ['shared-v2']
    candidates = [*(folder(key, alias) for key in keys for alias in aliases), legacy]
    if directory is not None and (PROC / 'self' / 'stat').exists():
        selected, remember = select_managed_source(root, shared, directory, request.get('threadId'),
                                                   prior, [remembered, shared, *candidates], plain_program)
        return selected, shared.name, announce, remember
    selected = prior or remembered or next((candidate for candidate in candidates if live_daemon(candidate)), shared)
    return selected, shared.name, announce, True
