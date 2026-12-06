/**
 * Produces candidate Desk v1 JSON for a curated card. Implementations may fail or return anything;
 * the relay validates every reply and enforces the deadline through `signal`.
 */
export interface DeskProvider {
  generate(cardId: string, signal: AbortSignal): Promise<string>;
}

/** Answers at once with a fixed one-lot desk and never touches the network. Local runs only. */
export const fakeProvider: DeskProvider = {
  async generate(cardId) {
    return JSON.stringify({ v: 1, cardId, intents: [{ side: "buy", lots: 1, offsetTicks: 0 }] });
  },
};
