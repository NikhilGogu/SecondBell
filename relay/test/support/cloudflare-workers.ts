/** Under Node, stands in for the runtime's `cloudflare:workers` module (see vitest.config.ts). */
export class DurableObject<Env = unknown> {
  constructor(
    protected readonly ctx: unknown,
    protected readonly env: Env,
  ) {}
}
