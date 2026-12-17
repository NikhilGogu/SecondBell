# Second Bell

Second Bell is my entry in the Android track of the PICO Space Program: a Kotlin app built with the PICO
Spatial SDK 6.3.4. Two miniature exchanges stand side by side and receive the same orders. Keep trading
matches every order on arrival. Pause and reopen halts for 5.0 s when a trade would print more than 3% away
from the $100.00 reference price, then reopens with one auction. Before each sell wave I predict whether the
pause gets the sixth seller, S6, a higher, the same or a lower price. I tested it on the official PICO
Emulator 6.3.0 and, for the release build, 6.3.1.

| Link | Address |
|---|---|
| Video and Devpost project page | https://devpost.com/software/second-bell-p2f7sm |
| Installable APK (GitHub release) | https://github.com/NikhilGogu/SecondBell/releases/tag/v1.0 |

The release APK is `SecondBell-f7-1ca3fe5-debug.apk`, built from commit `1b8bc44`: 35,338,499 bytes, SHA-256
`418d4c79718c856fb24ee2b7126e48c2febb2ab7b7967cd53d9be834d6541974`, package `phd.nikhil.secondbell`, version 1.0,
debug-signed with the certificate `C=US, O=Android, CN=Android Debug`. The emulator's app library lists it as
SecondBell.

## What it does

### Two lessons

Both books start with nine resting bids, from $100.00 down to $90.00, and three asks, from $100.20 to
$101.00. From 1.0 s, sellers S1 to S8 each sell 200 shares at market, 400 ms apart, so S6 arrives at 3.0 s.
Keep trading sells S6 to the best bid left, at $96.00, the moment it arrives. On Pause and reopen that trade
would print below the band floor of $97.00, so trading halts from 3.0 s to 8.0 s. S6, S7 and S8 wait for the
auction at 8.0 s, which trades their 600 shares at one price. The two lessons differ in one thing: whether
buyers come back during the pause (`app/src/main/java/phd/nikhil/secondbell/market/Lessons.kt`).

| Run (control on Home) | Orders that join the sell wave | Pause book at 8.0 s | S6, Keep trading | S6, Pause and reopen |
|---|---|---|---|---|
| Buyers come back | B1 to B5 bid from 4.2 s, 600 ms apart | Auction at 8.0 s: 600 traded at 99.00 | $96.00 after 0.0 s | $99.00 after 5.0 s |
| Nobody comes back | None | Auction at 8.0 s: 600 traded at 92.00 | $96.00 after 0.0 s | $92.00 after 5.0 s |

After the wave the control card shows the verdict, for example "With the pause, S6 sold for a lower price.",
both outcome lines and whether my prediction was right. `LessonGoldenTest` checks every trade above against
hand-calculated values.

### The news desk

The News control on Home (accessible name "Show the news cards") opens three fictional news cards.
Choosing a card closes the list to its headline, with a Recorded label beside it, and adds the card's
recorded desk to the wave: a fixed list of orders from `app/src/main/assets/desks/` that joins the Nobody
comes back wave from 4.2 s.

| Card | Pause book at 8.0 s | S6, Keep trading | S6, Pause and reopen | Verdict |
|---|---|---|---|---|
| Ostrel Power says its main plant is running again | 600 traded at 99.50 | $96.00 after 0.0 s | $99.50 after 5.0 s | Higher |
| Quillon Foods meets its sales goal but warns that costs are rising | 600 traded at 96.00 | $96.00 after 0.0 s | $96.00 after 5.0 s | The same |
| Varden Air grounds its newest jets for safety checks | 600 traded at 92.00 | $96.00 after 0.0 s | $92.00 after 5.0 s | Lower |

`RecordedDesksTest` checks these prices and the fills of every desk order on both exchanges.

### On the table

Place on the table opens a Full Space Stage and runs plane tracking for up to 5.0 s, looking for a table the
pair fits on.

- Table found: the pair stands on it. Until I have looked at the lesson, a cue card ahead of me says where it
  is, for example "Table found. Look down to see the lesson on it." The cue goes once the lesson's centre
  comes within 30 degrees of my gaze. In the emulator's living room the pair locks on the 0.79 x 0.48 m
  coffee table.
- No table: the lesson stands 1.2 m ahead of me and 0.5 m below eye level, with the note "No free table was
  found, so the lesson stands in front of you." The emulator's bedroom has only a 0.27 m table, so it shows
  this fallback.
- During a wave on the Stage, Pause and reopen queues orders on its waiting shelf. At the reopening the amber
  S6 ticket travels from the shelf to its fill (1.5 to 2.0 s in my host captures), and a positional bell
  rings from the pause stand (`app/src/main/assets/audio/exchange_bell.wav`).
- Look for a table again starts a new search. Back to the window closes the Stage.

### Receipts

All ten tickets (S1 to S8, Bid6 and Bid8) can be inspected. Show receipt opens a Receipts window beside the
books with the trader's order and, for each exchange, the shares filled, the average price and the wait. For
S6 in Nobody comes back it shows Average price $96.00 and Wait 0.0 s under Keep trading, and Average price
$92.00 and Wait 5.0 s under Pause and reopen.

### Live, off in this build

The default build has no relay address (`BuildConfig.RELAY_ORIGIN` is empty), shows no Live control and
makes no network calls. A build made with `-PsecondBellRelayUrl=https://<relay host>` adds Ask Live, which
posts `{"v":1,"cardId":"<id>"}` to `<relay host>/v1/desk` and runs the reply only if it decodes as a desk for
that card. `relay/` holds that relay, a Cloudflare Worker that would call Claude on Amazon Bedrock. It ships
with `LIVE` set to `off` and no credentials, so every request gets 503. `relay/RUNBOOK.md` lists the two
approvals needed to deploy it and to open it. I have not deployed the relay or made a Live run.

## Install and test

Judges: follow [docs/submission/judge-testing.md](docs/submission/judge-testing.md). In short: start the PICO
emulator, run `adb install -g SecondBell-f7-1ca3fe5-debug.apk` (expect `Success`), open SecondBell from
the app library and play the Varden Air lesson in its seven steps, from Home to Try again. No account, key or
network is needed, so you can test with airplane mode on.

## Build from source

Prerequisites:

- JDK 21. I built with JDK 21.0.13 on Windows, installed by `pico-cli doctor --fix`, and with Temurin
  21.0.13.1 on Linux.
- Android SDK with platform 35 (`compileSdk`, `targetSdk` and `minSdk` are 35). Gradle finds it through
  `ANDROID_HOME` or `sdk.dir` in `local.properties`, which Git ignores.
- Network access on the first build, to download Gradle 8.13, Android Gradle Plugin 8.13.2, Kotlin 2.1.20 and
  the PICO Spatial SDK 6.3.4 artifacts. The SDK comes from the Volcengine Maven repository
  (`https://artifact.bytedance.com/repository/Volcengine`, set in `settings.gradle.kts`).
- PICO Emulator 6.3.0 or 6.3.1 to run it. I installed it with PICO CLI 1.0.0 (`pico-cli emulator install`,
  `emulator create`, `emulator start`).

```bash
./gradlew testDebugUnitTest   # 222 tests in 29 test classes
./gradlew assembleDebug       # writes app/build/outputs/apk/debug/app-debug.apk
```

On Windows run `gradlew.bat` with the same tasks. Both tasks together took 3 min 2 s on my laptop. Do not
pass `-PsecondBellRelayUrl`: without it the build has no Live control and makes no network calls. The release
APK was built from commit `1b8bc44`. A build on another machine is signed with that machine's debug
key, so its SHA-256 differs from the release APK's even at that commit. Everything else matches: a Linux build
of an earlier commit, `e8e6f74`, was identical to the Windows build outside the APK signing block.

The relay and the project skills have their own tests:

```bash
cd relay && npm ci && npm test   # 123 Vitest tests; npm run typecheck for the TypeScript check
for folder in skills/*/scripts; do python3 -m unittest discover -s "$folder"; done   # 29 tests
```

The skill scripts use only the Python 3.10 standard library. I ran them with Python 3.14.5 and 3.12.3 (9, 13
and 7 tests).

## Repository layout

| Path | Contents |
|---|---|
| `app/src/main/java/phd/nikhil/secondbell/market/` | The matching engine (`Engine.kt`) and the two lessons (`Lessons.kt`) |
| `app/src/main/java/phd/nikhil/secondbell/content/` | Home (`HomeVolume.kt`), lesson state, receipts, the paired books (`pair/`), table placement (`placement/`) and the Stage (`stage/`) |
| `app/src/main/java/phd/nikhil/secondbell/news/` | The desk contract (`NewsContract.kt`), recorded desks and the strict decoder (`core/`), the opt-in Live client (`client/`) and the News control (`ui/`) |
| `app/src/main/assets/desks/` | The three cards and their recorded desks, written by `tools/desks/generate.py` from `spec/desks/curated-v1.json` |
| `relay/` | The closed-by-default Live relay (TypeScript, Cloudflare Workers) and its runbook |
| `skills/` | Project skills that repeat the emulator checks through the PICO CLI |
| `tools/demo-capture/` | Windows host capture of the emulator window; see `docs/demo-capture/README.md` |
| `docs/submission/` | Judge testing instructions |

## How I built it

Second Bell is Kotlin on the PICO Spatial SDK 6.3.4: a volumetric Home window, a Receipts window, and a Stage with
plane tracking, attachment panels and a positional sound. The matching engine (`market/Engine.kt`) runs both trading
rules on the same orders, and unit tests check every trade in the lessons and the news desks against hand-calculated
prices.

All testing happened in the official PICO Emulator, in the rooms `bedroom_day` and `livingroom_day`, driven by the
PICO CLI 1.0.0: installs, room backgrounds, screenshots, camera moves and checks of each control by its accessible
name. The project skills in `skills/` repeat those checks.

## License

MIT. See [LICENSE](LICENSE).
