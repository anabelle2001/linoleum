---
status: accepted
date: 2026-12-01
decision-makers: anabelle2001
---

# Record architecture decisions as Markdown ADRs; only humans decide

## Context and Problem Statement

Much of Linoleum's code is written by AI agents. We need a durable record of
*why* the project is shaped the way it is, and we need to keep the authority to
make those choices with people.

## Considered Options

* No written decisions
* Markdown Architectural Decision Records (MADR) in `docs/decisions/`

## Decision Outcome

Chosen option: MADR files in `docs/decisions/`, numbered `NNNN-title.md`,
using [`0000-template.md`](0000-template.md).

Rules:

1. **Only a human may set an ADR's `status` to `accepted`, `rejected`,
   `deprecated` or `superseded`**, and only a human may be listed in
   `decision-makers`.
2. Agents (Claude, Copilot, …) may *draft* ADRs, but always with
   `status: proposed` and an empty `decision-makers`. They must not change the
   status of an existing ADR.
3. A decision a human made elsewhere (chat, issue, PR comment) may be written
   down by an agent as `accepted` only when it quotes or links where that human
   made it.
4. Code may be written against a `proposed` ADR, but the PR must say so, so the
   human can reject the ADR before merging.

### Consequences

* Good, because reviewers can see which choices were deliberate and who made them.
* Bad, because agent-proposed ADRs can pile up waiting for a human.

## More Information

Decided by the project owner when the project was created. MADR: <https://adr.github.io/madr/>.
