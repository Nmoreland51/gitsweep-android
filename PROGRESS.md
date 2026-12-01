# GitSweep — progress ledger

## Phase 0 — Vision (agreed 2026-11-30)
Android app. You type any prompt, it searches GitHub as completely as GitHub allows, and it returns everything found.
- Claude turns the prompt into searches (like Chat GitHub, but with Anthropic models).
- Searches repos + READMEs + code, plus issues, commits and users.
- The phone talks directly to GitHub. No server, no content filter.

**Success means:** a prompt like "every PS4 game mod" returns all matching repos, including searches with more than 1,000 matches, on a real phone.

## Phase 1 — v0.1 build (2026-11-30)
| Item | Status |
|---|---|
| GitHub search client (pacing, rate-limit waits, retries) | Written |
| Date-slicing sweeper past the 1,000 cap | Written + unit-tested against a simulated GitHub |
| Claude planner + JSON parsing | Written; parser unit-tested |
| Keyword planner (no key needed) | Written + unit-tested |
| Results UI: tabs, filter, sort, open in browser | Written |
| Issue searches split into is:issue / is:pull-request (GitHub requirement) | Written + unit-tested |
| CSV export (share sheet) | Written |
| Settings: tokens, model, max results | Written |
| CI: tests → APK → release, same signing key every build | Written |

## Verification
| Check | Status |
|---|---|
| Search syntax (date slices, in:readme, is:issue/is:pull-request, author-date) against live GitHub | Verified 2026-11-30 by direct API calls |
| Date slices cover everything (topic:ps4: 9 + 628 + 1 created after midnight UTC = 638) | Verified; found and fixed a UTC-date bug |
| Unit tests pass in CI | Verified: build 1, all 13 tests passed |
| APK builds in CI | Verified: build 1, release build-1 |
| Live GitHub API calls from a phone | **Not verified yet** |
| Live Claude planning from a phone | **Not verified yet** |
| Emulator screenshot tour (real APK, live GitHub sweep) | Verified: build 1 swept 300 real repos (max set to 300 for the tour); screenshots on the `screenshots` branch |
| Install + UI on a real device | **Not verified yet** |

## Fixes after reviewing build 1 screenshots
- GitHub-calls counter stayed at 0 mid-sweep (counted per search, not per page). Now counts every page.
- Keyboard stayed open after tapping Sweep. Now closes.
- Keyword plan ran README matches first, so loose matches (Bloodborne, Half-Life SDK) filled the first 300. Now topic tags run first and README matches last.

## Next (not started)
- Run sweeps in a foreground service so they survive leaving the app
- Saved searches and "only show what's new since last sweep"
- Claude summary of results ("group these 2,000 repos by game")
- Edit the plan before sweeping
