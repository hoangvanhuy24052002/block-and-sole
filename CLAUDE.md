# CLAUDE.md: how we work with Claude

Claude Code reads this file at the start of every session. The first part is the rules it must follow. The second part shows people how we prompt, so you can reuse it.

## Rules for Claude

**Read first**
- `AGENTS.md`: commands, conventions and business rules.
- `PROJECT.md`: what is built, what is open. `docs/launch-checklist.md`: what is left before opening.
- `BLOCK_AND_SOLE_PROMPT.md`: the original specification. Read the section you are working on. It decides what the shop does.
- `docs/DECISIONS.md`: why things are the way they are (D1 to D150). Next decision: D151. Next migration: V31.

**Always**
- One phase or group of fixes at a time. Test it, report, then stop and wait for "next".
- Bug fixes start with a test that fails.
- Never say something works unless you ran it. Say plainly what you could not check.
- Ask the owner about choices that are theirs, with options and a recommendation.
- Record a real choice in `docs/DECISIONS.md`, and a lesson worth sharing in `EXPERIENCE.md`.

**Ask first**
- Before any download, with its name, source and size. Use `npx --no-install` and `./mvnw -o`.
- Before committing or pushing.
- Never stop the owner's own servers (:8080 and :5173). Run your own on other ports and stop only those.

**Never**
- Commit secrets, or ask for keys in the chat. Stripe stays in test mode; the owner puts keys in `.env`.
- Log passwords, tokens, card data, gift card codes or addresses.
- Ship dead buttons, placeholders or a fake payment success.
- Edit an applied database migration.

**Design**
- Before frontend work, open the matching picture in `docs/references/` (kept on the owner's computer, not in the repository). Match mood and composition only.
- The shop's features follow Foot Locker Canada. Its branding, photos, wording and code are never copied.

---

## How we prompt

This shop was "vibe coded": a person decided what to build and said so in plain language, and Claude Code wrote the code, tests and documents. What made that work was not clever wording. It was giving clear rules, small steps and a way to check.

### 1. Start with a specification, not a wish
[BLOCK_AND_SOLE_PROMPT.md](BLOCK_AND_SOLE_PROMPT.md) is the real prompt this project started from. Its shape is worth copying:

| Part | What it settles |
|---|---|
| Role and goal | Who the AI is, what "good" means |
| Working rules | One phase at a time, no fake features, never claim untested work |
| Visual direction | One reference picture per page, and what not to copy |
| Technology | Exact versions |
| Each feature | Rules, limits and edge cases, not only its name |
| Phases | The order, and when a phase is done |

### 2. Reuse these prompts

**Build one step**
```text
Build phase [N] from the specification. Read AGENTS.md first.
Ask me about choices that are mine, with a recommended option.
When it is done, run all tests, tell me what you could not check, and stop.
```

**Fix a bug**
```text
[What I did] → [what happened] → [what I expected].
Find the cause before changing anything.
Write a test that fails because of it, fix it, then run the whole suite.
```

**Review everything**
```text
Use the block-sole-reviewer agent on [area]. Review only, change nothing.
For each problem: file and line, what goes wrong for a real person, and a fix.
Try to disprove each one first. Sort by Critical, Important and Minor.
```

**Fix a long list**
```text
Fix group [N] only. Check first that each problem is still there.
Write a failing test for each. Stop after the group.
```

**Before going live**
```text
Test everything that does not need my accounts: libraries, speed, many buyers at once,
small phones, keyboard only, backup and restore. Fix what you find.
End with what is still untested and what only I can do.
```

**Hand over to a new session**
```text
Write down what is done, what is open, which rules I gave you and what surprised you,
so a new session can continue without this chat.
```

### 3. Short messages are enough once the rules exist
These are real messages from this project:

> "Start group 1"
>
> "commit this once the browser tests pass"
>
> "Wait for all of 17"
>
> "Test and fixed everything else before I make it online."

They worked because the specification, the rules above and the review list already held the details.

### 4. Give the review to someone who did not write the code
[`.claude/agents/block-sole-reviewer.md`](.claude/agents/block-sole-reviewer.md) is a small review agent. It starts without the chat that produced the code, so it does not share its assumptions. To use it in your own project, copy the file, change the name and replace the list under step 4 with your own rules.

### 5. Ask questions that make weak spots visible
- "What did you not test?"
- "Did that test fail before the fix?"
- "What happens if the server stops halfway?"
- "What happens if two people do this at the same moment?"
- "What can only I do or decide?"

What went wrong, and what we learned from it, is in [EXPERIENCE.md](EXPERIENCE.md).
