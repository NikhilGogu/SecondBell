#!/usr/bin/env python3
"""Lists, waits for and taps Second Bell controls by accessible name through PICO's semantic interaction.

    pico_ui.py list [--text WORD]
    pico_ui.py wait "<name prefix>" [--timeout SECONDS]
    pico_ui.py tap "<name prefix>"

Names match by prefix, ignoring case. The device is $ANDROID_SERIAL (default emulator-5554), or --device
before the command. pico-cli is looked up on PATH; when it runs elsewhere, set $PICO_CLI to the command
that starts it, for example PICO_CLI="cmd.exe /c pico-cli" in WSL.
"""
from __future__ import annotations

import argparse
import json
import os
import shlex
import shutil
import subprocess
import sys
import time
from typing import Callable

PACKAGE = "phd.nikhil.secondbell"
DEFAULT_SERIAL = "emulator-5554"

Pico = Callable[[list[str]], dict]


class PicoError(RuntimeError):
    pass


def pico_command() -> list[str]:
    configured = os.environ.get("PICO_CLI")
    if configured:
        return shlex.split(configured)
    found = shutil.which("pico-cli")
    if not found:
        raise PicoError("pico-cli is not on PATH; set PICO_CLI to the command that runs it")
    return [found]


def parse_reply(output: str) -> dict:
    """pico-cli can print notices around its JSON reply, so the reply is decoded from the first brace."""
    start = output.find("{")
    if start < 0:
        raise PicoError(f"pico-cli gave no JSON: {output.strip()[:300]}")
    reply, _ = json.JSONDecoder().raw_decode(output, start)
    return reply


def run_pico(arguments: list[str]) -> dict:
    completed = subprocess.run(pico_command() + arguments, capture_output=True, text=True)
    return parse_reply(completed.stdout.replace("\r", ""))


def query_controls(pico: Pico, serial: str, text: str | None = None) -> list[dict]:
    arguments = ["interact", "query", "--device", serial, "--package", PACKAGE,
                 "--compact", "--format", "json", "--include-hidden", "--limit", "100"]
    if text:
        arguments += ["--text", text]
    return (pico(arguments).get("data") or {}).get("controls") or []


def is_named(control: dict, prefix: str) -> bool:
    return (control.get("name") or "").lower().startswith(prefix.lower())


def find_control(pico: Pico, serial: str, prefix: str) -> dict | None:
    """Stage controls are listed only with --include-hidden while the Stage holds Full Space, and an unfiltered
    query can stop at its limit before reaching them, so the query is narrowed to the name's first word."""
    controls = query_controls(pico, serial, prefix.split()[0]) or query_controls(pico, serial)
    return next((control for control in controls if is_named(control, prefix)), None)


def tap(pico: Pico, serial: str, control: dict) -> dict:
    click = next((action for action in control.get("actions") or [] if action.get("key") == "click"), None)
    if click is None:
        raise PicoError(f"'{control.get('name')}' publishes no click action")
    reply = pico(["interact", "act", "--device", serial, "--package", PACKAGE, "--node", control["node"],
                  "--action-id", str(click["id"]), "--refresh", "auto", "--compact", "--format", "json"])
    status = str(reply.get("tool_status", "")).upper()
    if "FAIL" in status or "ERROR" in status:
        raise PicoError(f"tap on '{control.get('name')}' failed: {reply.get('summary')}")
    return reply


def wait_for(pico: Pico, serial: str, prefix: str, timeout_s: float, poll_s: float = 2.0,
             clock: Callable[[], float] = time.monotonic, sleep: Callable[[float], None] = time.sleep) -> dict:
    deadline = clock() + timeout_s
    while True:
        control = find_control(pico, serial, prefix)
        if control:
            return control
        if clock() >= deadline:
            raise TimeoutError(f"no control named '{prefix}' within {timeout_s:g} s")
        sleep(poll_s)


def parse_arguments(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Drive Second Bell's controls by accessible name.")
    parser.add_argument("--device", default=os.environ.get("ANDROID_SERIAL", DEFAULT_SERIAL))
    commands = parser.add_subparsers(dest="command", required=True)
    listing = commands.add_parser("list", help="print the names of the controls on show")
    listing.add_argument("--text", help="only controls whose text contains this word")
    waiting = commands.add_parser("wait", help="wait until a control with this name prefix shows")
    waiting.add_argument("name")
    waiting.add_argument("--timeout", type=float, default=60)
    tapping = commands.add_parser("tap", help="tap the first control with this name prefix")
    tapping.add_argument("name")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None, pico: Pico = run_pico) -> int:
    args = parse_arguments(argv)
    try:
        if args.command == "list":
            for control in query_controls(pico, args.device, args.text):
                print(control.get("name") or "(unnamed)")
        elif args.command == "wait":
            print(wait_for(pico, args.device, args.name, args.timeout)["name"])
        else:
            control = find_control(pico, args.device, args.name)
            if control is None:
                raise PicoError(f"no control named '{args.name}'; run 'list' to see the names on show")
            reply = tap(pico, args.device, control)
            print(f"{control['name']} -> {reply.get('tool_status')} {reply.get('summary') or ''}".rstrip())
    except (PicoError, TimeoutError) as error:
        print(error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
