#!/usr/bin/env python3
"""Configure local SMTP without modifying unrelated environment settings."""

import argparse
import getpass
import os
import re
import stat
import subprocess
import tempfile
import warnings
from datetime import datetime
from pathlib import Path


ROOT = Path(__file__).resolve().parent.parent
ENV_FILE = ROOT / ".env"

SMTP_KEYS = (
    "SMTP_HOST",
    "SMTP_PORT",
    "SMTP_USERNAME",
    "SMTP_PASSWORD",
    "SMTP_AUTH",
    "SMTP_STARTTLS",
    "SMTP_STARTTLS_REQUIRED",
    "SMTP_SSL",
    "MAIL_FROM",
)

ASSIGNMENT = re.compile(
    r"^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*="
)


def git(*args):
    return subprocess.run(
        ["git", "-C", str(ROOT), *args],
        capture_output=True,
        text=True,
        check=False,
    )


def validate_file(path):
    if path.is_symlink():
        raise ValueError("Symbolic links are not supported.")

    relative = str(path.relative_to(ROOT))

    tracked = git("ls-files", "--", relative)

    if tracked.returncode != 0:
        raise ValueError("Git validation failed.")

    if tracked.stdout.strip():
        raise ValueError("Environment file is tracked by Git.")

    ignored = git("check-ignore", "--quiet", "--", relative)

    if ignored.returncode != 0:
        raise ValueError("Environment file is not Git-ignored.")


def read_env():
    validate_file(ENV_FILE)

    if not ENV_FILE.is_file():
        raise ValueError(".env does not exist.")

    content = ENV_FILE.read_bytes().decode("utf-8")

    validate_env_format(content)

    return content


def validate_env_format(content):
    """Reject unsupported multiline dotenv values before editing."""

    for line in content.splitlines():
        stripped = line.strip()

        if not stripped or stripped.startswith("#"):
            continue

        match = ASSIGNMENT.match(line)

        if not match:
            raise ValueError("Unsupported dotenv line format.")

        value = line.split("=", 1)[1].lstrip()

        if value.startswith(("'", '"')):
            quote = value[0]
            escaped = False
            closed = False

            for character in value[1:]:
                if escaped:
                    escaped = False
                    continue

                if character == "\\":
                    escaped = True
                    continue

                if character == quote:
                    closed = True
                    break

            if not closed:
                raise ValueError(
                    "Multiline dotenv values are not supported."
                )

        elif value.endswith("\\"):
            raise ValueError(
                "Multiline dotenv values are not supported."
            )


def read_settings(content):
    settings = {}

    for line in content.splitlines():
        match = ASSIGNMENT.match(line)

        if match and match.group(1) in SMTP_KEYS:
            key = match.group(1)
            settings[key] = line.split("=", 1)[1].strip()

    return settings


def gmail_settings(email=None):
    if email is None:
        email = input("Gmail address: ")

    email = email.strip()

    if not re.fullmatch(
        r"[A-Za-z0-9][A-Za-z0-9._+%-]*@gmail\.com",
        email,
        re.IGNORECASE,
    ):
        raise ValueError("A valid Gmail address is required.")

    answer = input(
        "Apply gmail configuration? [y/N]: "
    ).strip().lower()

    if answer not in ("y", "yes"):
        return None

    with warnings.catch_warnings():
        warnings.simplefilter("error", getpass.GetPassWarning)
        password = "".join(
            getpass.getpass("Google App Password: ").split()
        )

    if not re.fullmatch(r"[A-Za-z0-9]{16}", password):
        raise ValueError("Invalid Google App Password format.")

    return {
        "SMTP_HOST": "smtp.gmail.com",
        "SMTP_PORT": "465",
        "SMTP_USERNAME": email,
        "SMTP_PASSWORD": password,
        "SMTP_AUTH": "true",
        "SMTP_STARTTLS": "false",
        "SMTP_STARTTLS_REQUIRED": "false",
        "SMTP_SSL": "true",
        "MAIL_FROM": email,
    }


def mailpit_settings():
    return {
        "SMTP_HOST": "mailpit",
        "SMTP_PORT": "1025",
        "SMTP_USERNAME": "",
        "SMTP_PASSWORD": "",
        "SMTP_AUTH": "false",
        "SMTP_STARTTLS": "false",
        "SMTP_STARTTLS_REQUIRED": "false",
        "SMTP_SSL": "false",
        "MAIL_FROM": "no-reply@example.com",
    }


def update_content(content, settings):
    newline = "\r\n" if "\r\n" in content else "\n"
    result = []

    for line in content.splitlines(keepends=True):
        match = ASSIGNMENT.match(line)

        if match and match.group(1) in SMTP_KEYS:
            continue

        result.append(line)

    updated = "".join(result)

    if updated and not updated.endswith(("\n", "\r")):
        updated += newline

    updated += "".join(
        f"{key}={settings[key]}{newline}"
        for key in SMTP_KEYS
    )

    return updated


def secure_backup(content):
    timestamp = datetime.now().strftime("%Y%m%d-%H%M%S-%f")
    backup = ROOT / f".env.smtp-backup.{timestamp}"

    validate_file(backup)

    fd = os.open(
        backup,
        os.O_WRONLY | os.O_CREAT | os.O_EXCL,
        0o600,
    )

    with os.fdopen(fd, "wb") as stream:
        stream.write(content.encode("utf-8"))

    return backup


def atomic_write(content):
    fd, name = tempfile.mkstemp(
        prefix=".env.smtp-tmp.",
        dir=ROOT,
    )

    temp = Path(name)

    try:
        with os.fdopen(fd, "wb") as stream:
            stream.write(content.encode("utf-8"))
            stream.flush()
            os.fsync(stream.fileno())

        validate_file(temp)

        if os.name != "nt":
            os.chmod(temp, stat.S_IRUSR | stat.S_IWUSR)

        os.replace(temp, ENV_FILE)

    finally:
        if temp.exists():
            temp.unlink()


def show_status(content):
    settings = read_settings(content)

    for key in SMTP_KEYS:
        value = settings.get(key, "")

        if key == "SMTP_PASSWORD":
            value = "CONFIGURED" if value else "NOT CONFIGURED"

        print(f"{key}: {value}")


def main():
    parser = argparse.ArgumentParser(
        description="Configure local Gmail SMTP or Mailpit."
    )

    parser.add_argument(
        "mode",
        choices=("gmail", "mailpit", "status"),
    )

    parser.add_argument(
        "--email",
        help="Gmail address (gmail mode only).",
    )

    args = parser.parse_args()

    if args.email is not None and args.mode != "gmail":
        parser.error("--email requires gmail mode")

    stage = "environment validation"

    try:
        original = read_env()

        if args.mode == "status":
            show_status(original)
            return 0

        stage = "SMTP input and credential validation"

        settings = (
            gmail_settings(args.email)
            if args.mode == "gmail"
            else mailpit_settings()
        )

        if settings is None:
            print("Cancelled. No changes made.")
            return 0

        stage = "configuration preparation"

        updated = update_content(original, settings)

        if updated == original:
            print("SMTP configuration is already up to date.")
            return 0

        if args.mode == "mailpit":
            stage = "configuration confirmation"

            answer = input(
                "Apply mailpit configuration? [y/N]: "
            ).strip().lower()

            if answer not in ("y", "yes"):
                print("Cancelled. No changes made.")
                return 0

        stage = "environment revalidation"

        if read_env() != original:
            raise ValueError(".env changed during configuration.")

        stage = "secure backup"
        backup = secure_backup(original)

        stage = "atomic environment update"
        atomic_write(updated)

        print(f"BACKUP: {backup.name}")
        print("SMTP CONFIGURATION: UPDATED")
        print("Unrelated environment settings preserved.")
        print("Docker containers have not been restarted.")

        show_status(updated)

        return 0

    except (
        OSError,
        ValueError,
        UnicodeError,
        EOFError,
        getpass.GetPassWarning,
    ):
        print(f"ERROR: SMTP configuration failed during {stage}.")
        return 1

    except KeyboardInterrupt:
        print("\nCancelled.")
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
