/** A curated news card. Clients send only its ID; this text is all a provider ever sees of it. */
export interface Card {
  id: string;
  headline: string;
  context: string;
}

// The app's curated cards (app/src/main/assets/desks/cards.json), copied verbatim; test/desk.test.ts checks they match.
export const CARDS: ReadonlyMap<string, Card> = new Map(
  [
    {
      id: "ostrel-restart",
      headline: "Ostrel Power says its main plant is running again",
      context: "A report this morning said Ostrel's largest power plant would be shut for months. The company says a fault stopped it for an hour, engineers have fixed it, and its plans for the year are unchanged.",
    },
    {
      id: "quillon-costs",
      headline: "Quillon Foods meets its sales goal but warns that costs are rising",
      context: "Quillon sold as much as it promised this season. It also says flour and shipping now cost more, so its profit next year may be smaller than planned.",
    },
    {
      id: "varden-grounded",
      headline: "Varden Air grounds its newest jets for safety checks",
      context: "Inspectors found a wiring fault on Varden's newest planes. The jets stay on the ground until each one has been checked, which the airline says could take weeks.",
    },
  ].map((card): [string, Card] => [card.id, card]),
);

/** The fixed instructions sent with every card. */
export const DESK_INSTRUCTIONS = [
  "You run one trading desk in a classroom market game about a single fictional stock.",
  "Read the news card and decide how your desk reacts in the seconds after it lands.",
  "Call submit_desk once, with v set to 1, cardId copied exactly from the card, and 1 to 4 limit orders.",
  "Each order has a side (buy or sell), lots (1, 2 or 3) and offsetTicks, a whole number from -2 to 2",
  "that places the order that many ticks above (positive) or below (negative) the reference price.",
  "The card is fictional and says nothing about real companies or markets.",
].join(" ");

export function cardPrompt(card: Card): string {
  return `Card ID: ${card.id}\nHeadline: ${card.headline}\n${card.context}`;
}
