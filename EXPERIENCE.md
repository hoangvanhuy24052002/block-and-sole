# EXPERIENCE.md: what went wrong, and what we learned

This shop was vibe coded with Claude Code. The AI wrote fast, and most of it worked. This page is about the rest: real problems from this project, how they were found, how they were fixed, and what to ask for so that you avoid them.

## The short version

1. **Passing tests do not mean the code is right.** With 544 tests passing, a review still found 102 problems, three of them critical.
2. **The expensive bugs sit between features**, not inside them: payment and stock, password and email, draw and checkout.
3. **Ask for a failing test first.** It proves that the bug was real and that the fix works.
4. **Do not rerun a test that fails now and then until it passes.** Find out why.
5. **Look at the pages yourself.** Measurements miss things a person sees in a second.
6. **Practise the bad days**: a crash, a restore, a failed payment.
7. **Fixes cause bugs too.** Run everything again afterwards.

## Money and stock

### 1. Charged, but no order
- **Problem:** a customer could pay and get nothing.
- **Cause:** Stripe's message was saved as "handled" before it was processed. If the server failed in between, Stripe's second try was ignored.
- **Fix:** a message counts as handled only once everything is finished, and every step can safely run twice.
- **Ask for:** "What happens if the server stops halfway through this?"

### 2. The last pair, sold twice
- **Problem:** a payment arriving just as the 15-minute hold ended could sell a pair that was already gone.
- **Fix:** a late payment is confirmed only if the shoe, coupon, gift card and points can all still be had. Otherwise it is refunded in full.
- **Check:** 500 simulated shoppers went for 15 pairs at once. Exactly 15 orders were paid.
- **Ask for:** "Test this with many people doing it at the same moment."

### 3. `1,50` refunded $150
- **Problem:** staff who type a comma for cents would have refunded a hundred times too much.
- **Fix:** a comma is accepted only where it separates thousands.
- **Ask for:** "Try the odd ways real people type this."

### 4. A discount that cost more
- **Problem:** 5% off a $100 bag took it below the free delivery limit, so the customer paid more.
- **Fix:** a promotion is chosen by the total with delivery, not by the size of the discount.
- **Ask for:** "Show me a case where this feature makes the customer worse off."

## Accounts and email

### 5. A password reset that did not lock the thief out
- **Problem:** someone who knew the old password could ask for an email change, and that link still worked after the owner reset the password.
- **Fix:** changing or resetting a password cancels all older links.
- **Ask for:** "Someone already has the password. What can they still do after I reset it?"

### 6. One double-click, two campaigns
- **Problem:** clicking Schedule twice on a new campaign would email everyone twice.
- **Fix:** repeat clicks are blocked, including in the short moment after saving.
- **Ask for:** "Double-click every button that sends, pays or creates something."

### 7. "Fixed", but only half
- **Problem:** a silent mail server could stop refunds and other background work. A time limit was added and it was called done. A later check showed that slow email could still hold up everything else, because all jobs shared one queue.
- **Fix:** email runs separately.
- **Ask for:** "Check that this is really fixed. Try to prove that it is not."

## Tests and tools

### 8. Green tests, broken headline
- **Problem:** a fix for long words on small phones split a word of the home page headline on computers: "WHAT'" and "S". All 742 tests passed, and it was already pushed.
- **How we found it:** by looking at a screenshot while choosing pictures for the README.
- **Fix:** the headline was corrected, and the browser tests now look for split words in headings on every page they photograph. On its first full run, that check found a second one: a French heading on phones, "KILOMÈTR" and "ES".
- **Ask for:** "Show me the page before and after."

### 9. The test that failed "now and then"
- **Problem:** one checkout test sometimes hung, passed when repeated, and was put down to timing. Twice.
- **Cause:** it waited for all network traffic to stop, including a request to Stripe's own site that sometimes never finished. Blocking that site on purpose made it hang every time.
- **Fix:** the wait is limited, and the test still fails if one of our own requests hangs.
- **Ask for:** "Make this failure happen on purpose, then explain it."

### 10. Right on one computer's clock
- **Problem:** offer dates labelled as store time used the time zone of the computer they were typed on. After the fix a browser test failed, because it had made the same mistake.
- **Fix:** every date field in the admin uses the store's time zone.
- **Ask for:** "What if this person is in another time zone?"

### 11. A limit that would block real customers
- **Problem:** only 30 people an hour could start a shopping bag from one internet address. Phone companies put many customers behind one address.
- **How we found it:** our own test shoppers were blocked.
- **Fix:** 300 an hour. The limit on checkout attempts stays low, because each one holds stock.
- **Ask for:** "Who gets hurt by this limit besides attackers?"

## Going live

### 12. It worked until it ran like production
- **Problem:** photos over 1 MB were refused, and every page called itself "Page not found". Neither happened in the normal development setup.
- **Cause:** the production web server has its own upload limit and its own way of filling in page titles.
- **Fix:** a practice copy of the real setup runs on the developer's computer, and it is tested too.
- **Ask for:** "Run it the way the real server will."

### 13. Backups that could not all be restored
- **Problem:** the backup ran without errors, but only the newest copy could be restored, and a second backup in the same hour removed the first.
- **How we found it:** by deleting the practice shop and rebuilding it from the backup.
- **Ask for:** "Delete the practice copy and bring it back. Compare both."

### 14. Not solved: Java stops on Windows
- **Problem:** twice, during heavy testing on Windows, the server stopped by itself (exit code -1073741819) and left no report.
- **What we know:** it has not happened in the Linux version that the real server uses. When that one was crashed on purpose, the shop was back in 16 seconds.
- **What we do not know:** the cause.
- **Lesson:** write down what you could not explain. "It works now" is not an answer.

## Working with an AI

### 15. It did something it was not asked to do
- **Problem:** in an early phase the AI downloaded a tool without asking.
- **Fix:** a written rule: ask before every download, commit and push. Rules in a file last; reminders in a chat get lost.

### 16. Two sessions, one folder
- **Problem:** one session was upgrading the framework while another was asked to fix bugs in the same files.
- **Fix:** the second one waited until the first was finished and committed. If a test had failed, nobody could have told whose change broke it.

### 17. Long chats forget
- **Problem:** after many hours, older parts of a chat are shortened, and details get lost.
- **Fix:** rules, decisions and open points live in files, not in the chat.

### 18. Photos with someone else's logo
- **Problem:** two of the first three campaign photos turned out to show another brand's mark, visible only at full size.
- **Fix:** every photo is checked at full size, and a section without a photo shows the shop's own pattern.
- **Lesson:** you are responsible for what the AI picks.

## What this does not prove

- No real customer has used the shop, and no real payment has gone through it.
- The AI wrote both the code and most of the tests, so they can share the same blind spot. The separate review helped, but it is the same kind of AI.
- A lawyer, an accountant and a French speaker still have to check what no test can.

**Do not take real money with a vibe-coded shop until people who are qualified have looked at the parts that can hurt someone:** payments, tax, privacy and security.
