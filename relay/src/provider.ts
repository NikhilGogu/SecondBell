/**
 * Produces candidate Desk v1 JSON for a curated card. Implementations may fail or return anything;
 * the relay validates every reply and enforces the deadline through `signal`.
 */
export interface DeskProvider {
  generate(cardId: string, signal: AbortSignal): Promise<string>;
}

export type AnswerProblem = "status" | "unreadable" | "not_one_desk";

/**
 * The provider answered, so its call is known to be over, but the answer is unusable: an error
 * status, a reply too large or malformed to read, or not exactly one desk. Any other failure leaves
 * it uncertain whether the provider is still working.
 */
export class UnusableAnswer extends Error {
  constructor(
    readonly problem: AnswerProblem,
    readonly status?: number,
  ) {
    super(problem);
  }
}

/** Answers at once with a fixed one-lot desk and never touches the network. Local runs only. */
export const fakeProvider: DeskProvider = {
  async generate(cardId) {
    return JSON.stringify({ v: 1, cardId, intents: [{ side: "buy", lots: 1, offsetTicks: 0 }] });
  },
};
