# GitSweep

An Android app that sweeps GitHub from a plain-English prompt ("find every PS4 game mod") and gives you back everything it found: repos, README matches, code, issues and PRs, commits and users.

- **Claude plans the searches.** Your prompt goes to Claude once. It returns 10–40 GitHub search queries covering synonyms, topic tags and related projects. With no Anthropic key, a free keyword planner is used instead.
- **Straight to GitHub.** The phone calls the GitHub API directly. There's no server in between.
- **Past the 1,000 cap.** GitHub returns at most 1,000 results per search. When a search matches more, GitSweep splits it into date ranges until each range fits, then pages through all of them.
- **No content filter.** The app adds no blocklist and doesn't screen prompts or results.

## Install

1. Open the repo's **Releases** page on your phone (signed in to GitHub) and download the newest `GitSweep-N.apk`.
2. Open it and allow installs from your browser if Android asks.
3. Later builds are signed with the same key, so they install over the old one.

## Setup (in the app's Settings)

| Setting | Where to get it | What happens without it |
|---|---|---|
| GitHub token | github.com → Settings → Developer settings → Personal access tokens (fine-grained, public read-only is enough) | 10 searches/min, and no code search |
| Anthropic API key | console.anthropic.com → API keys | The free keyword planner is used |
| Claude model | Default `claude-sonnet-5-5`; `claude-haiku-5-5` is cheaper | — |
| Stop after N results per type | Default 0 = never stop, fetch everything | — |

## Limits and where they come from

| Limit | Source | Can it be changed? |
|---|---|---|
| 1,000 results per search | GitHub | Worked around by date slicing (repos, issues, commits, users) |
| Code search capped at 1,000 per query and only searches up to 4,000 matching repos | GitHub | No. Code search has no date qualifier to split on. The log says when a query hits the cap. |
| 30 searches/min, code search on its own smaller quota | GitHub | No. The app spends the full quota immediately, runs code search in parallel on its separate quota, and waits only for GitHub's reset. About 3,000 results/min. |
| Issue searches must say issue or PR | GitHub | Handled: the app runs each issue search once for issues and once for PRs. |
| Repos GitHub has removed | GitHub | No tool can find them. |
| Claude may decline some prompts | Anthropic (provider) | The app falls back to the keyword planner and says so in the log. |
| Stop after N results per type | **Off by default** | Settings. Only applies if you set a number. |

Keys are stored in the app's private storage on the phone. They're sent only to `api.github.com` and `api.anthropic.com`.

## Proof

Every build installs the real APK on an Android 14 emulator, runs a live sweep against GitHub, and saves screenshots to the `screenshots` branch.

## Build it yourself

Every push to `main` runs unit tests, builds the APK and publishes a release (`.github/workflows/build.yml`). To build locally, open the folder in Android Studio and run the app.
