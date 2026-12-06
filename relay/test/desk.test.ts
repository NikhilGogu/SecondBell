import { existsSync, readdirSync, readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { CARDS } from "../src/cards";
import { validateDesk } from "../src/desk";

const RECORDED_DESKS = new URL("../../app/src/main/assets/desks/", import.meta.url);

describe("Desk v1", () => {
  it("accepts every boundary value and returns a clean copy", () => {
    const intents = [
      { side: "buy", lots: 1, offsetTicks: -2 },
      { side: "sell", lots: 3, offsetTicks: 2 },
      { side: "buy", lots: 2, offsetTicks: 0 },
      { side: "sell", lots: 1, offsetTicks: -1 },
    ];
    const reply = JSON.stringify({ intents, cardId: "any-card", v: 1 });
    expect(validateDesk("any-card", reply)).toEqual({ ok: true, value: { v: 1, cardId: "any-card", intents } });
  });

  // JSON.parse keeps the last of two repeated fields and reads 1.0 as 1; the app's reader refuses both.
  it.each([
    ["a repeated field", `{"v":1,"cardId":"any-card","cardId":"any-card","intents":[{"side":"buy","lots":1,"offsetTicks":0}]}`],
    ["a repeated intent field", `{"v":1,"cardId":"any-card","intents":[{"side":"sell","side":"buy","lots":1,"offsetTicks":0}]}`],
    ["a field repeated through an escape", `{"v":1,"\\u0076":1,"cardId":"any-card","intents":[{"side":"buy","lots":1,"offsetTicks":0}]}`],
    ["v written as 1.0", `{"v":1.0,"cardId":"any-card","intents":[{"side":"buy","lots":1,"offsetTicks":0}]}`],
    ["lots written as 2.0", `{"v":1,"cardId":"any-card","intents":[{"side":"buy","lots":2.0,"offsetTicks":0}]}`],
    ["offsetTicks written as 1e0", `{"v":1,"cardId":"any-card","intents":[{"side":"buy","lots":1,"offsetTicks":1e0}]}`],
    ["lots written as 10E-1", `{"v":1,"cardId":"any-card","intents":[{"side":"buy","lots":10E-1,"offsetTicks":0}]}`],
  ])("rejects %s, as the app does, though JSON.parse accepts it", (_, text) => {
    expect(() => JSON.parse(text)).not.toThrow();
    expect(validateDesk("any-card", text).ok).toBe(false);
  });

  // Every recorded desk in the app validates here, and the relay serves exactly the app's cards.
  it.skipIf(!existsSync(RECORDED_DESKS))("agrees with the app's recorded desks, card for card", () => {
    const files = readdirSync(RECORDED_DESKS).filter((name) => name.endsWith(".json") && name !== "cards.json");
    const recordedIds = files.map((name) => {
      const text = readFileSync(new URL(name, RECORDED_DESKS), "utf8");
      const { cardId } = JSON.parse(text);
      expect(validateDesk(cardId, text), name).toMatchObject({ ok: true });
      return cardId;
    });
    expect(recordedIds.sort()).toEqual([...CARDS.keys()].sort());
  });
});
