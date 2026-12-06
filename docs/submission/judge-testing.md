# Second Bell: judge testing instructions

Second Bell needs no account, no sign-in and no network connection. The APK has no relay address, so it
shows no Live control and makes no network calls. I ran every check below on PICO Emulator 6.3.0.

## What you need

- The official PICO emulator, running. With the PICO CLI: `pico-cli emulator start --avd <your AVD>`.
- `adb` from the Android SDK platform tools (`pico-cli doctor --fix` installs them), or the PICO CLI alone.
- The APK: [PENDING: release link]. File `SecondBell-0425f10-debug.apk`, 35,007,776 bytes, built from
  commit `0425f10`.

## 1. Check and install the APK

Its SHA-256 is `a2e7a9cfd7dfaebeea40d7ddb4b9e6d7e528ee3695083bf1661bd49f79638da5`.

```bash
sha256sum SecondBell-0425f10-debug.apk                 # Linux; on macOS: shasum -a 256 <file>
```

```powershell
Get-FileHash .\SecondBell-0425f10-debug.apk -Algorithm SHA256
```

Install it with its permission granted, using either command:

```bash
adb install -g SecondBell-0425f10-debug.apk            # prints Success
pico-cli app install SecondBell-0425f10-debug.apk -g
```

The APK is debug-signed (certificate `C=US, O=Android, CN=Android Debug`). `-g` grants
`com.picovr.permission.SPATIAL_DATA`, which table placement needs. Without `-g` the app asks for it when the
Stage opens. If you deny it, the lesson stands in front of you and a note says that spatial data access was
not given.

## 2. Choose the room, then launch

Table placement depends on the emulator room. Set the room before you launch the app:

```bash
pico-cli emulator config set background bedroom_day       # no free table: the fallback
pico-cli emulator config set background livingroom_day    # a 0.79 x 0.48 m coffee table: the table lock and the cue
```

Start with the bedroom. Open SecondBell from the app library, or run
`pico-cli app launch phd.nikhil.secondbell`. About 15 s after launch, the Home window shows both books, Keep
trading and Pause and reopen, with ten tickets, and the question "Does pausing trading protect the next
seller?"

## 3. Lesson: Buyers come back

1. Select Buyers come back.
2. Select a prediction: Higher, The same or Lower. Start the sell wave stays disabled until you choose one.
3. Select Start the sell wave. The card reads "Sell wave playing: ... of 8.0 s", and the Pause and reopen
   book reads Paused from 3.0 s.
4. At 8.0 s the pause book reads "Auction at 8.0 s: 600 traded at 99.00".
5. Expected on the card: "With the pause, S6 sold for a higher price.", "Keep trading: $96.00 after 0.0 s"
   and "Pause and reopen: $99.00 after 5.0 s".
6. Select Try again to return to the prediction.

## 4. Lesson: Nobody comes back

Repeat section 3 with Nobody comes back. Expected: "Auction at 8.0 s: 600 traded at 92.00", "With the pause,
S6 sold for a lower price.", "Keep trading: $96.00 after 0.0 s" and "Pause and reopen: $92.00 after 5.0 s".

## 5. News desk: Varden Air

1. Select News (its accessible name is Show the news cards). Three headlines appear.
2. Select "Varden Air grounds its newest jets for safety checks". The list closes, and the card shows the
   label Recorded beside the Varden Air headline. There is no Ask Live control. Select News again to see
   the headlines with the card's story below them.
3. Select Lower, then Start the sell wave.
4. Expected: "Auction at 8.0 s: 600 traded at 92.00", "With the pause, S6 sold for a lower price.", "Keep
   trading: $96.00 after 0.0 s", "Pause and reopen: $92.00 after 5.0 s" and "You predicted lower, and you
   were right."
5. Optional: the Ostrel Power card gives S6 $99.50 after 5.0 s (Higher) and the Quillon Foods card $96.00
   after 5.0 s (The same). Buyers come back or Nobody comes back ends the news run.

## 6. Place on the table: the bedroom fallback

1. Select Place on the table. The Stage opens around you, and a card reads "Looking for a table to put the
   lesson on."
2. The search lasts 5 s once the Stage is open. Then the card reads "No free table was found, so the lesson
   stands in front of you." The two books, the ten tickets and the control card stand about 1.2 m ahead of
   you, and the Home window reads "The lesson is in your room".
3. Run a wave from the Stage's control card. A news card chosen on Home keeps running here. Pause and reopen
   queues S6, S7 and S8 on its waiting shelf. At 8.0 s the amber S6 ticket travels from the shelf to its
   fill. The bell that rings at the reopening is silent on a muted emulator.
4. In this bedroom view the ticket row stands in front of the control card's verdict and outcome lines. The
   runs in the Home window (sections 3 to 5) show those lines in full, and the Receipts window (section 8)
   shows S6's prices and waits.
5. Look for a table again starts a new search. Back to the window closes the Stage and returns to Home.

## 7. Place on the table: the living room and the cue

1. Close the app (`adb shell am force-stop phd.nikhil.secondbell`), set `livingroom_day` and launch again.
2. Select Place on the table. Within the 5 s search the pair locks on the coffee table, and a cue ahead of
   you reads "Table found. Look down to see the lesson on it."
3. Look down at the table, for example with `pico-cli camera move --text "look down 65 degrees"`. The lesson
   stands on the coffee table and the cue is gone. After `pico-cli camera reset` the cue stays gone until the
   lesson is placed again.

## 8. Receipts

1. After a wave, select the S6 ticket (its accessible action is Inspect S6), then Show receipt. Any ticket
   can be selected the same way.
2. A Receipts window opens beside the books with "Receipt for S6", "Sell 200 shares at the market price,
   sent at 3.0 s." and "The same order went to both exchanges." After the Nobody comes back or Varden Air
   wave it shows Filled 200 of 200 shares, Average price $96.00 and Wait 0.0 s under Keep trading, and Filled
   200 of 200 shares, Average price $92.00 and Wait 5.0 s under Pause and reopen. The first time it opens,
   the window can take several seconds to appear (8.5 s in one run).

## Expected results

| Run | Pause book at 8.0 s | S6, Keep trading | S6, Pause and reopen | Verdict |
|---|---|---|---|---|
| Buyers come back | 600 traded at 99.00 | $96.00 after 0.0 s | $99.00 after 5.0 s | Higher |
| Nobody comes back | 600 traded at 92.00 | $96.00 after 0.0 s | $92.00 after 5.0 s | Lower |
| News: Ostrel Power | 600 traded at 99.50 | $96.00 after 0.0 s | $99.50 after 5.0 s | Higher |
| News: Quillon Foods | 600 traded at 96.00 | $96.00 after 0.0 s | $96.00 after 5.0 s | The same |
| News: Varden Air | 600 traded at 92.00 | $96.00 after 0.0 s | $92.00 after 5.0 s | Lower |

To remove the app: `adb uninstall phd.nikhil.secondbell`.
