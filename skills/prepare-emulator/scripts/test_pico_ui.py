import io
import os
import unittest
from contextlib import redirect_stderr, redirect_stdout
from unittest import mock

import pico_ui

START = {"name": "Start the sell wave", "node": "n_start", "actions": [{"key": "click", "id": 16}]}


class FakePico:
    """Answers interact query from controls keyed by the --text filter (None when unfiltered)."""

    def __init__(self, controls_by_text: dict, act_reply: dict | None = None):
        self.controls_by_text = controls_by_text
        self.act_reply = act_reply or {"tool_status": "SUCCESS", "summary": "clicked"}
        self.calls: list[list[str]] = []

    def __call__(self, arguments: list[str]) -> dict:
        self.calls.append(arguments)
        if arguments[:2] == ["interact", "query"]:
            text = arguments[arguments.index("--text") + 1] if "--text" in arguments else None
            return {"data": {"controls": self.controls_by_text.get(text, [])}}
        return self.act_reply


class ParseReplyTest(unittest.TestCase):
    def test_skips_notices_before_and_after_the_reply(self):
        self.assertEqual({"data": {}}, pico_ui.parse_reply('Checking knowledge...\n{"data": {}}\nDone.\n'))

    def test_output_without_json_is_an_error(self):
        with self.assertRaises(pico_ui.PicoError):
            pico_ui.parse_reply("adb: device offline")


class FindControlTest(unittest.TestCase):
    def test_narrows_the_query_to_the_first_word_and_ignores_case(self):
        pico = FakePico({"start": [START]})

        self.assertEqual(START, pico_ui.find_control(pico, "emulator-5554", "start the sell"))
        self.assertIn("--include-hidden", pico.calls[0])
        self.assertEqual("start", pico.calls[0][pico.calls[0].index("--text") + 1])

    def test_falls_back_to_an_unfiltered_query(self):
        pico = FakePico({None: [START]})

        self.assertEqual(START, pico_ui.find_control(pico, "emulator-5554", "Start the sell wave"))
        self.assertNotIn("--text", pico.calls[1])

    def test_a_name_that_only_contains_the_prefix_does_not_match(self):
        pico = FakePico({"Higher": [{"name": "Predict higher", "node": "n_higher", "actions": []}]})

        self.assertIsNone(pico_ui.find_control(pico, "emulator-5554", "Higher"))


class TapTest(unittest.TestCase):
    def test_sends_the_click_action_of_the_current_node(self):
        control = {"name": "Try again", "node": "n_retry",
                   "actions": [{"key": "long_click", "id": 3}, {"key": "click", "id": 16}]}
        pico = FakePico({})

        pico_ui.tap(pico, "emulator-5554", control)

        act = pico.calls[0]
        self.assertEqual(["interact", "act"], act[:2])
        self.assertEqual("n_retry", act[act.index("--node") + 1])
        self.assertEqual("16", act[act.index("--action-id") + 1])
        self.assertEqual("emulator-5554", act[act.index("--device") + 1])

    def test_a_failed_action_is_an_error(self):
        pico = FakePico({}, act_reply={"tool_status": "failed", "summary": "node is stale"})

        with self.assertRaisesRegex(pico_ui.PicoError, "node is stale"):
            pico_ui.tap(pico, "emulator-5554", START)

    def test_a_control_without_a_click_action_is_an_error(self):
        with self.assertRaises(pico_ui.PicoError):
            pico_ui.tap(FakePico({}), "emulator-5554", {"name": "Recorded desk", "node": "n_label", "actions": []})


class WaitTest(unittest.TestCase):
    def test_returns_the_control_once_it_shows(self):
        answers = iter([[], [], [START]])
        pico = lambda arguments: {"data": {"controls": next(answers)}}

        control = pico_ui.wait_for(pico, "emulator-5554", "Start", timeout_s=10, clock=lambda: 0.0, sleep=lambda _: None)

        self.assertEqual(START, control)

    def test_gives_up_after_the_timeout(self):
        now = iter(range(100))

        with self.assertRaisesRegex(TimeoutError, "Try again"):
            pico_ui.wait_for(FakePico({}), "emulator-5554", "Try again", timeout_s=5,
                             clock=lambda: float(next(now)), sleep=lambda _: None)


class MainTest(unittest.TestCase):
    def test_tapping_an_unknown_name_fails_and_says_how_to_see_the_names(self):
        stderr = io.StringIO()
        with redirect_stderr(stderr), redirect_stdout(io.StringIO()):
            status = pico_ui.main(["tap", "Ask Live"], pico=FakePico({}))

        self.assertEqual(1, status)
        self.assertIn("run 'list'", stderr.getvalue())

    def test_lists_the_names_on_show(self):
        stdout = io.StringIO()
        with redirect_stdout(stdout):
            status = pico_ui.main(["--device", "emulator-5556", "list"], pico=FakePico({None: [START]}))

        self.assertEqual(0, status)
        self.assertEqual("Start the sell wave\n", stdout.getvalue())

    def test_pico_cli_command_comes_from_the_environment(self):
        with mock.patch.dict(os.environ, {"PICO_CLI": "cmd.exe /c pico-cli"}):
            self.assertEqual(["cmd.exe", "/c", "pico-cli"], pico_ui.pico_command())


if __name__ == "__main__":
    unittest.main()
