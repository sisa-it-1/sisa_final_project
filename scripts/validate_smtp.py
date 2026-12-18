import contextlib
import hashlib
import importlib.util
import io
import os
import stat
import subprocess
import sys
import tempfile
from pathlib import Path
from unittest.mock import patch


ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts/configure_smtp.py"

sys.dont_write_bytecode = True

spec = importlib.util.spec_from_file_location(
    "configure_smtp", SCRIPT
)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

real_env = ROOT / ".env"
original_hash = (
    hashlib.sha256(real_env.read_bytes()).hexdigest()
    if real_env.is_file()
    else None
)

FAKE_EMAIL = "smtp-test@gmail.com"
FAKE_PASSWORD = "abcdefghijklmnop"

passed = 0


def check(name, condition):
    global passed

    if not condition:
        raise AssertionError(name)

    passed += 1
    print(f"{name}: PASS")


def git(root, *args):
    return subprocess.run(
        ["git", "-C", str(root), *args],
        capture_output=True,
        text=True,
        check=True,
    )


def run_cli(
    mode,
    answers=(),
    password=FAKE_PASSWORD,
    extra_args=(),
    expected_password_calls=None,
):
    output = io.StringIO()

    with (
        patch.object(
            sys, "argv",
            ["configure_smtp.py", mode, *extra_args]
        ),
        patch("builtins.input", side_effect=list(answers)),
        patch.object(
            module.getpass, "getpass", return_value=password
        ) as password_prompt,
        contextlib.redirect_stdout(output),
    ):
        result = module.main()

        if expected_password_calls is not None:
            check(
                "PASSWORD PROMPT CALL COUNT",
                password_prompt.call_count
                == expected_password_calls,
            )

    return result, output.getvalue()


def unrelated(content):
    return "".join(
        line
        for line in content.splitlines(keepends=True)
        if not (
            (match := module.ASSIGNMENT.match(line))
            and match.group(1) in module.SMTP_KEYS
        )
    )


with tempfile.TemporaryDirectory(
    prefix="issue170-smtp-"
) as directory:

    root = Path(directory)
    env = root / ".env"

    git(root, "init", "-q")

    (root / ".gitignore").write_text(
        ".env\n.env.*\n", encoding="utf-8"
    )

    original = (
        "# Existing configuration\n"
        "MYSQL_DATABASE=final_project\n"
        "MYSQL_PASSWORD=fake-db-password\n"
        "REDIS_PASSWORD=fake-redis-password\n"
        "JWT_ACCESS_TOKEN_SECRET=fake-jwt-secret\n"
        "\n"
        "SMTP_HOST=mailpit\n"
        "SMTP_PORT=1025\n"
        "SMTP_HOST=duplicate-host\n"
        "SMTP_PASSWORD=\n"
        "MAIL_FROM=no-reply@example.com\n"
        "# Preserve this comment\n"
        "REPORT_ENABLED=true\n"
    )

    env.write_bytes(original.encode("utf-8"))

    module.ROOT = root
    module.ENV_FILE = env

    print("===== GMAIL CONFIGURATION =====")

    result, output = run_cli(
        "gmail", [FAKE_EMAIL, "y"]
    )

    updated = env.read_bytes().decode("utf-8")
    settings = module.read_settings(updated)

    check("GMAIL COMMAND", result == 0)
    check("SMTP HOST", settings["SMTP_HOST"] == "smtp.gmail.com")
    check("SMTP PORT", settings["SMTP_PORT"] == "465")
    check("SMTP AUTH", settings["SMTP_AUTH"] == "true")
    check("SMTP SSL", settings["SMTP_SSL"] == "true")
    check("STARTTLS DISABLED", settings["SMTP_STARTTLS"] == "false")
    check(
        "STARTTLS REQUIRED DISABLED",
        settings["SMTP_STARTTLS_REQUIRED"] == "false",
    )
    check("SMTP USERNAME", settings["SMTP_USERNAME"] == FAKE_EMAIL)
    check("MAIL FROM", settings["MAIL_FROM"] == FAKE_EMAIL)
    check("PASSWORD STORED", settings["SMTP_PASSWORD"] == FAKE_PASSWORD)
    check("PASSWORD NOT DISPLAYED", FAKE_PASSWORD not in output)

    print("\n===== DATA PRESERVATION =====")

    check(
        "UNRELATED SETTINGS PRESERVED",
        unrelated(original) == unrelated(updated),
    )

    for key in module.SMTP_KEYS:
        count = sum(
            1
            for line in updated.splitlines()
            if (
                (match := module.ASSIGNMENT.match(line))
                and match.group(1) == key
            )
        )

        check(f"UNIQUE {key}", count == 1)

    print("\n===== BACKUP AND SECURITY =====")

    backups = list(root.glob(".env.smtp-backup.*"))

    check("BACKUP CREATED", len(backups) == 1)
    check(
        "BACKUP CONTENT PRESERVED",
        backups[0].read_bytes() == original.encode("utf-8"),
    )

    git(root, "check-ignore", "--quiet", ".env")
    check("ENV GIT IGNORED", True)

    git(
        root,
        "check-ignore",
        "--quiet",
        backups[0].name,
    )
    check("BACKUP GIT IGNORED", True)

    if os.name != "nt":
        check(
            "ENV PERMISSION 600",
            stat.S_IMODE(env.stat().st_mode) == 0o600,
        )
        check(
            "BACKUP PERMISSION 600",
            stat.S_IMODE(backups[0].stat().st_mode) == 0o600,
        )

    result, output = run_cli("status")

    check("STATUS COMMAND", result == 0)
    check("STATUS PASSWORD MASKED", FAKE_PASSWORD not in output)

    print("\n===== CANCELLATION AND VALIDATION =====")

    before = env.read_bytes()

    result, output = run_cli("mailpit", ["n"])

    check("CANCEL COMMAND", result == 0)
    check("CANCEL PRESERVES ENV", env.read_bytes() == before)

    result, output = run_cli(
        "gmail", [FAKE_EMAIL, "y"], password="invalid"
    )

    check("INVALID PASSWORD REJECTED", result != 0)
    check("INVALID PASSWORD PRESERVES ENV", env.read_bytes() == before)

    result, output = run_cli(
        "gmail", ["invalid-email"]
    )

    check("INVALID EMAIL REJECTED", result != 0)
    check("INVALID EMAIL PRESERVES ENV", env.read_bytes() == before)


    print("\n===== CLI INPUT HARDENING =====")

    before = env.read_bytes()
    backup_count = len(list(root.glob(".env.smtp-backup.*")))

    result, output = run_cli(
        "gmail",
        ["n"],
        extra_args=["--email", FAKE_EMAIL],
        expected_password_calls=0,
    )

    check("GMAIL CANCEL COMMAND", result == 0)
    check("GMAIL CANCEL PRESERVES ENV", env.read_bytes() == before)
    check(
        "GMAIL CANCEL CREATES NO BACKUP",
        len(list(root.glob(".env.smtp-backup.*"))) == backup_count,
    )

    result, output = run_cli(
        "gmail",
        extra_args=["--email", "invalid-email"],
        expected_password_calls=0,
    )

    check("INVALID CLI EMAIL REJECTED", result != 0)
    check("INVALID CLI EMAIL PRESERVES ENV", env.read_bytes() == before)
    check(
        "SAFE ERROR STAGE DISPLAYED",
        "SMTP input and credential validation" in output,
    )

    invalid_password = "invalid-secret"

    result, output = run_cli(
        "gmail",
        ["yes"],
        password=invalid_password,
        extra_args=["--email", FAKE_EMAIL],
        expected_password_calls=1,
    )

    check("INVALID CLI PASSWORD REJECTED", result != 0)
    check("INVALID CLI PASSWORD HIDDEN", invalid_password not in output)
    check("INVALID CLI PASSWORD PRESERVES ENV", env.read_bytes() == before)
    check(
        "FAILED INPUT CREATES NO BACKUP",
        len(list(root.glob(".env.smtp-backup.*"))) == backup_count,
    )

    alternate_email = "smtp-alternate@gmail.com"

    result, output = run_cli(
        "gmail",
        ["yes"],
        extra_args=["--email", alternate_email],
        expected_password_calls=1,
    )

    check("CLI EMAIL COMMAND", result == 0)

    cli_settings = module.read_settings(
        env.read_bytes().decode("utf-8")
    )

    check("CLI EMAIL APPLIED", cli_settings["SMTP_USERNAME"] == alternate_email)
    check("CLI MAIL FROM APPLIED", cli_settings["MAIL_FROM"] == alternate_email)
    check("YES CONFIRMATION ACCEPTED", cli_settings["SMTP_SSL"] == "true")
    check("CLI PASSWORD HIDDEN", FAKE_PASSWORD not in output)

    before = env.read_bytes()

    for mode in ("mailpit", "status"):
        with contextlib.redirect_stderr(io.StringIO()):
            try:
                run_cli(
                    mode,
                    extra_args=["--email", FAKE_EMAIL],
                )
            except SystemExit as exc:
                check(f"EMAIL OPTION REJECTED FOR {mode}", exc.code == 2)
            else:
                raise AssertionError("Invalid CLI option accepted")

    check("INVALID CLI OPTIONS PRESERVE ENV", env.read_bytes() == before)

    print("\n===== MAILPIT RESTORE =====")

    result, output = run_cli("mailpit", ["y"])

    restored = env.read_bytes().decode("utf-8")

    check("MAILPIT COMMAND", result == 0)
    check(
        "MAILPIT SETTINGS RESTORED",
        module.read_settings(restored) == module.mailpit_settings(),
    )
    check(
        "UNRELATED SETTINGS STILL PRESERVED",
        unrelated(original) == unrelated(restored),
    )
    check("GMAIL PASSWORD REMOVED", FAKE_PASSWORD not in restored)

    print("\n===== TRACKED FILE PROTECTION =====")

    git(root, "add", "-f", ".env")

    before = env.read_bytes()

    result, output = run_cli("mailpit")

    check("TRACKED ENV REJECTED", result != 0)
    check("TRACKED ENV PRESERVED", env.read_bytes() == before)

    print("\n===== LINE ENDING CHECK =====")

    crlf = original.replace("\n", "\r\n")
    changed = module.update_content(
        crlf, module.mailpit_settings()
    )

    check(
        "CRLF PRESERVED",
        "\n" not in changed.replace("\r\n", ""),
    )
    check(
        "CRLF UNRELATED SETTINGS PRESERVED",
        unrelated(crlf) == unrelated(changed),
    )

print("\n===== REAL PROJECT SAFETY =====")

check(
    "REAL PROJECT ENV UNCHANGED",
    (
        hashlib.sha256(real_env.read_bytes()).hexdigest()
        if real_env.is_file()
        else None
    ) == original_hash,
)

print("\n===== DOTENV FORMAT VALIDATION =====")

valid_cases = {
    "NORMAL VALUES": "MYSQL_PASSWORD=test123\n",
    "QUOTED VALUES": 'MYSQL_PASSWORD="test123"\n',
    "SINGLE QUOTED VALUES": "MYSQL_PASSWORD='test123'\n",
    "EMPTY VALUES": "SMTP_PASSWORD=\n",
    "COMMENTS": "# Comment\nSMTP_PORT=465\n",
    "EXPORT VALUES": "export SMTP_PORT=465\n",
    "CRLF VALUES": "SMTP_PORT=465\r\n",
}

invalid_cases = {
    "MULTILINE SINGLE QUOTE":
        "MYSQL_PASSWORD='first\nSMTP_HOST=second'\n",
    "MULTILINE DOUBLE QUOTE":
        'MYSQL_PASSWORD="first\nSMTP_HOST=second"\n',
    "LINE CONTINUATION":
        "MYSQL_PASSWORD=first\\\nsecond\n",
    "UNSUPPORTED LINE":
        "invalid line\n",
}

for name, content in valid_cases.items():
    module.validate_env_format(content)
    check(name, True)

for name, content in invalid_cases.items():
    try:
        module.validate_env_format(content)
    except ValueError:
        check(f"{name} REJECTED", True)
    else:
        raise AssertionError(name)

print("\n===== FINAL RESULT =====")
print(f"CHECKS PASSED: {passed}")
print("SMTP SCRIPT VALIDATION: PASS")
