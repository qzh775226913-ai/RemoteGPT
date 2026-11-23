"""Resolve compatible hosted sessions before attaching an SSH route."""
import hashlib
import json
import os
import re
import shlex
import shutil
from pathlib import Path
from uuid import uuid4


def live_daemon(folder):
    """Check an existing daemon without attaching and evicting its phone peer."""
    try:
        pid = int((folder / 'daemon.pid').read_text())
        os.kill(pid, 0)
        return (folder / 'socket').exists()
    except (OSError, ValueError):
        return False


def launch_identity(command):
    """Identify plain Codex launches while keeping custom shell commands exact."""
    match = re.fullmatch(r"""[ \t]*(codex|/[\w./+-]+|'[^'\r\n]+'|"[^"\\$`\r\n]+")[ \t]+app-server[ \t]*""", command)
    if not match:
        return '', [command]
    program = match[1]
    if program.startswith(("'", '"')):
        program = program[1:-1]
    if program != 'codex' and not (program.startswith('/') and Path(program).name == 'codex'):
        return '', [command]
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
    try:
        value = (folder / ('route-' + launch_key + '.id')).read_text()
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


def announce_attachment(folder, launch_key):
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
    if identity:
        try:
            write_atomically(folder.parent / ('route-' + launch_key + '.json'), json.dumps(attachment))
        except OSError:
            pass  # The current connection can still hand off using its folder identity.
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
    shared = folder('shared-v3', executable) if executable else folder('shared-v2', command)
    if announce:
        prior = verified_folder(root, shared.name, request)
        if prior is None:
            try:
                remembered = json.loads((root / ('route-' + shared.name + '.json')).read_text())
                prior = verified_folder(root, shared.name, remembered)
            except (OSError, ValueError):
                pass
        if prior is not None:
            return prior, shared.name, announce
    # Retain live profile-keyed hosts and older exact-command hosts during upgrades.
    keys = [key for key in identities if isinstance(key, str) and key] + ['shared-v2']
    for key in keys:
        for alias in aliases:
            candidate = folder(key, alias)
            if live_daemon(candidate):
                return candidate, shared.name, announce
    return shared, shared.name, announce
