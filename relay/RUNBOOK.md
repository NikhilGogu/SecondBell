# Second Bell relay: runbook

The relay is a Cloudflare Worker behind the app's Live action. It ships closed: the committed
`wrangler.jsonc` sets `LIVE` to `off` and holds no provider credentials, so every desk request gets
503 and nothing leaves Cloudflare. Opening Live takes two separate approvals from the entrant: one to
deploy, and a later one to enable egress.

## Contract

`POST /v1/desk` with `Content-Type: application/json` and `{"v":1,"cardId":"<id>"}` (at most 256
bytes of strict UTF-8), as frozen in `app/src/main/java/phd/nikhil/secondbell/news/NewsContract.kt`.
The Worker answers only at that path on its own origin; no proxy strips a prefix for it. The app's
relay address must therefore be the bare HTTPS origin with no path, such as
`https://second-bell-relay.<subdomain>.workers.dev`, because the app appends `/v1/desk` itself.

| Status | When |
| --- | --- |
| 200 | Desk v1 for that card, validated and re-serialized |
| 400 | Not JSON, not strict UTF-8, not exactly `{"v":1,"cardId":"<id>"}` (a repeated field or `v` written as `1.0` counts), too large, or a body that never fully arrived |
| 404 | Not a curated card, or another path |
| 429 | Client window, global allowance or in-flight cap reached |
| 503 | Live off, Live settings unusable, or the quota ledger failed |
| 502 | Provider error, or a reply that is not exactly one Desk v1 for the card |
| 504 | No provider answer within `PROVIDER_TIMEOUT_MS` |

## Layout

- `src/index.ts`: Worker entry; builds Live dependencies only when the kill switch reads `on`.
- `src/relay.ts`: the endpoint, in the order kill switch, request check, quota, provider, validation.
- `src/desk.ts`: request parser and Desk v1 validator. `src/cards.ts`: card IDs and fixed prompts.
- `src/json.ts`: the strict JSON reader behind both, a mirror of the app's `Json.kt`.
- `src/body.ts`: bounded, strict UTF-8 reads of request bodies and Bedrock replies.
- `src/quota.ts`: `QuotaLedger`, the SQLite Durable Object that holds every counter.
- `src/provider.ts`: the replaceable `DeskProvider.generate(cardId, signal)` and the local fake.
- `src/bedrock.ts`, `src/sigv4.ts`: Claude on Amazon Bedrock with Signature Version 4.
- `src/config.ts`: reads and bounds the settings below.

## How spend stays bounded

- **Kill switch.** Only `LIVE=on` passes the first check. Any other value answers 503 before the body
  is read, a counter is touched or provider settings are parsed.
- **Fixed prompts.** Clients send a card ID only. No client text reaches the model.
- **Atomic quota before every call.** In one transaction the ledger checks and records
  `CLIENT_LIMIT` calls per `CLIENT_WINDOW_SECONDS` per client (keyed by a SHA-256 of the client
  address, so many people behind one network share a window), the lifetime allowance
  `GLOBAL_LIMIT`, and `MAX_IN_FLIGHT` relay attempts in flight. If the ledger errors, the answer
  is 503. The allowance is never refunded: a call that fails or times out still counts, because AWS
  may bill a call the relay stopped waiting for.
- **Leases on attempts in flight.** The relay frees a call's slot as soon as the provider answers,
  with a desk or an error. After a timeout, or a failure that leaves the outcome unknown such as a
  connection dropped before or during Bedrock's reply, the slot stays taken until its lease
  expires, `PROVIDER_TIMEOUT_MS` plus 5 s after the grant. This limits how many attempts the relay
  starts. It is not proof that Bedrock has stopped computing a call the relay gave up on.
- **Hard caps in code.** Request 256 bytes; Bedrock request body under 4 KiB for every card (tested);
  output 256 tokens; Bedrock reply 16 KiB, counted in bytes before any parsing; desk 4 KiB; one
  attempt with no retries. Settings outside these ceilings are
  refused, which keeps Live closed: client limit 1 to 20, window 60 s to 1 day, allowance 1 to 500,
  in flight 1 to 4, deadline 1 to 20 s.
- **Validation.** Bedrock's reply must hold exactly one `submit_desk` call. Its input is checked as
  the exact text Bedrock sent, by a reader that matches the app's: no repeated fields, whole numbers
  written as integers (`1`, never `1.0` or `1e0`), Desk v1 for the requested card. Anything else
  gets a fixed 502.
- **No redirects.** The signed Bedrock call sets `redirect: "error"`, which the
  `fetch_redirect_error` compatibility flag in `wrangler.jsonc` enables, so the signature and session
  token never follow a redirect to another host.
- **Logs.** Fixed event codes only (`live_settings_unusable`, `quota_unavailable`, `provider_timeout`,
  `provider_unreachable`, `provider_status`, `provider_unreadable`, `provider_not_one_desk`,
  `desk_rejected`), with Bedrock's numeric HTTP status after `provider_status`. Never bodies,
  headers, addresses, exception text or secrets.

**Maximum configured usage** is `GLOBAL_LIMIT` x (5,000 input tokens + 256 output tokens). The input
bound holds because each request body is under 4 KiB, so under 4,096 tokens, plus Bedrock's tool-use
system prompt of a few hundred tokens. With the committed `GLOBAL_LIMIT` of 40 that is at most
200,000 input and 10,240 output tokens for the life of the deployment, whatever clients do.

## Local work (no accounts)

    npm ci
    npm test            # Vitest under Node: fakes, the real ledger SQL on node:sqlite, no network
    npm run typecheck

For a local relay, `cp .dev.vars.example .dev.vars && npm run dev`, then
`curl -s -X POST localhost:8787/v1/desk -H 'Content-Type: application/json' -d '{"v":1,"cardId":"ostrel-restart"}'`. It answers from the
fake provider, which refuses every non-local hostname, so it can never pass for Live once deployed.
`send_metrics` is false, so Wrangler sends no usage data for this project.

## Gate 1: approval to deploy (no egress)

Needs the entrant's explicit go to deploy. Nothing in this gate can reach a provider or bill: no
credentials exist and `LIVE` is `off`.

1. Confirm the account is still on Workers Free (dashboard, Workers & Pages, Plans). Free cannot
   bill; past its daily caps Cloudflare refuses requests (error 1027) instead. The caps are shared by
   every Worker on the account (100,000 requests a day, 10 ms CPU per request), and Durable Objects
   on Free have their own daily allowance, so deploy close to the demo and delete afterwards.
2. From WSL in `relay/`: `npm ci && . ~/.cloudflare.env && npm run deploy`.
3. Check that it is closed:
   `curl -s -o /dev/null -w '%{http_code}\n' -X POST https://second-bell-relay.<subdomain>.workers.dev/v1/desk -H 'Content-Type: application/json' -d '{"v":1,"cardId":"ostrel-restart"}'`
   prints `503`.
4. That HTTPS origin, with no path, is the fixed relay URL the entrant approves for the app's
   BuildConfig field.

## Gate 2: approval to enable egress

A separate go, given only after every item below is confirmed in writing. If any is not confirmed,
or zero spend cannot be assured, Live stays off.

1. **Model access.** Bedrock access to the chosen Claude model in the chosen region, including
   Anthropic's first-use form, and the exact model or inference profile ID (for example
   `eu.anthropic.claude-haiku-4-5-20251001-v1:0` from `eu-west-2`, if it is offered there).
2. **Coverage of the maximum.** Price the maximum configured usage above at the current Bedrock rates
   for that model, region and profile. Confirm that the account's credits apply to Claude on Bedrock
   (promotional credits often exclude AWS Marketplace charges, and third-party models may bill that
   way), that the remaining balance covers the maximum, and what stops charges beyond the credits
   (for example an AWS free plan that cannot charge a card). Billing alerts are not a cap.
3. **Least privilege.** A dedicated IAM role whose only permission is `bedrock:InvokeModel` on that
   one profile and the model behind it:

   ```json
   {
     "Version": "2012-10-17",
     "Statement": [
       {
         "Effect": "Allow",
         "Action": "bedrock:InvokeModel",
         "Resource": "arn:aws:bedrock:REGION:ACCOUNT_ID:inference-profile/PROFILE_ID"
       },
       {
         "Effect": "Allow",
         "Action": "bedrock:InvokeModel",
         "Resource": "arn:aws:bedrock:*::foundation-model/MODEL_ID",
         "Condition": {
           "StringEquals": {
             "bedrock:InferenceProfileArn": "arn:aws:bedrock:REGION:ACCOUNT_ID:inference-profile/PROFILE_ID"
           }
         }
       }
     ]
   }
   ```

   Use short-lived credentials for the demo window
   (`aws sts assume-role --role-arn <role> --role-session-name second-bell-demo --duration-seconds 3600`):
   they expire on their own.

Then:

4. Put the region and model ID in `wrangler.jsonc` (`BEDROCK_REGION`, `BEDROCK_MODEL_ID`) and commit
   them; they are not secret.
5. Store the credentials as Worker secrets, typed at the prompt and never written to a file:
   `npx wrangler secret put AWS_ACCESS_KEY_ID`, then `AWS_SECRET_ACCESS_KEY` and `AWS_SESSION_TOKEN`.
6. Open the window: `. ~/.cloudflare.env && npx wrangler deploy --var LIVE:on`. The committed file
   still says `off`, so any later plain deploy closes Live again.
7. One test call should return 200 with a desk. It uses one unit of the allowance.

## Shutdown

Any one step stops egress. At the end of the demo do all of them, in this order.

1. `. ~/.cloudflare.env && npm run deploy` redeploys the committed config with `LIVE=off`; it takes
   effect within seconds. Without the CLI: dashboard, Workers & Pages, second-bell-relay, Settings,
   Variables and Secrets, set `LIVE` to `off`, Deploy.
2. `npx wrangler secret delete AWS_ACCESS_KEY_ID`, then `AWS_SECRET_ACCESS_KEY` and `AWS_SESSION_TOKEN`.
3. In AWS, let the session credentials expire or revoke the role's sessions, and detach the policy.
4. When the demo is over, `npx wrangler delete` removes the Worker and its ledger.

If the allowance runs out mid-demo, clients get 429 and the app offers the recorded run. The ledger
keeps its count across deploys; raising `GLOBAL_LIMIT` grants more calls and needs a fresh Gate 2.

## Open items that need the entrant's accounts

- Workers Free still active, and enough of the account's shared daily requests left on demo day.
- Bedrock model access, region and exact model or inference profile ID, and where that profile routes.
- The current Bedrock price for that model and profile; credits that cover it; what stops charges
  beyond them.
- The IAM policy's ARNs and its `bedrock:InferenceProfileArn` condition, checked against AWS's
  documentation at activation.
- The relay's card IDs and prompts in `src/cards.ts` must match the app's curated cards;
  `test/desk.test.ts` compares them with `app/src/main/assets/desks/` once those files exist.
- Another credit source, such as future portal credits, would be one more `DeskProvider`; nothing
  here depends on one.
