# Live map panel (port of lot-map)

Project: `/home/kamil/Documents/Tools/fabric-manager`

## Context

[lot-map](https://github.com/alexeyw/lot-map) (MIT) is a Claude Code mod. It shows a live map beside the chat:
every tool call sends a pulse from the centre to its station (You, Model, Memory, Files, Shell, Web, Browser,
Agents, Skills, Hooks), with errors in red, a context ring and a feed of the last 16 rows. Inside a terminal it
draws text only and needs at least 144 columns. FabricManager gets a native JavaFX version: a right-hand panel
for the selected Claude tab, drawn on a Canvas.

What exists (scout report, 2026-11-11):
- `claude/ClaudeEvents.java` installs the `fabric-notify` hook plugin (`HOOKS` list, `command()`,
  `TRANSCRIPT_CAPTURE`). The hooks write only a state word to `$FABRIC_EVENTS/$FABRIC_SESSION`, with no tool
  name and no call start or end. `ClaudeEvents.Watcher` (daemon thread plus `Platform.runLater`) reads the new
  lines of each file.
- Context % already exists: `FabricManagerApp.refreshContext` → `TranscriptUsage.refresh()` fills `contextLabels`.
- Right slot of the root `BorderPane` = `AgentsPanel` (toggle at `FabricManagerApp.java:320`).
- Keys come from the `Shortcut` enum. `KeySheet` renders F1, and `ShortcutTest` fails when a key is missing
  from the README table. Settings: `SettingsWindow` `bool(GENERAL, …)` rows, as for `SHOW_AGENTS`.
- Tests: JUnit 6, headless JavaFX, `FxHarness`. Pattern: `AgentsPanelE2ETest`.

Decision: the data comes from **hooks**, not from tailing the transcript. Hooks fire at the real start and end
of each call and carry `tool_name`, `tool_input` and `tool_use_id` as JSON on stdin. The transcript stays
the source for context %, and for model steps in Stage 4.

## Stage 1 — Tool feed and board model — done 2026-11-11

- In `ClaudeEvents`, add feed hooks for `PreToolUse` (no matcher), `PostToolUse`, `PostToolUseFailure`,
  `SubagentStart`, `SubagentStop`, `UserPromptSubmit` and `Stop`. Each one appends its stdin JSON as one line
  (newlines stripped, no jq) to `$FABRIC_EVENTS/$FABRIC_SESSION.feed`. Keep the existing state-word hooks
  unchanged.
- The Watcher sends `.feed` lines to a new event type and does not send them to the state words. When a
  `.feed` file passes 2 MB, truncate it.
- `claude/live/FeedEvent` parses one line (Jackson): event, tool, input, toolUseId, agentId, error. A
  broken line is skipped and never throws.
- `claude/live/LiveBoard` (pure, one per tab):
  - Keeps the last 80 entries and pairs Pre and Post calls by `tool_use_id`.
  - Keeps per-station counts and fault counts; the fault counts are cleared on `UserPromptSubmit`.
  - Tracks the running subagents.

Done when:
- `ClaudeEventsTest` asserts that `hooksJson()` holds a `PreToolUse` feed entry with no matcher, plus the six
  other feed events, and that the old state-word entries are unchanged.
- `FeedEventTest` parses a real PreToolUse sample, a PostToolUseFailure sample and a broken line. The broken
  line is skipped, and nothing throws.
- `LiveBoardTest`: a Pre then Post pair → one `ok` entry; a Pre then Failure pair → `err`, with a fault count
  of 1; `UserPromptSubmit` clears the faults; SubagentStart/Stop adds and removes the agent.
- `./gradlew test` is green.

## Stage 2 — Station classifier (port of lot-map `classify`) — done 2026-11-11

- `claude/live/Stations`: an enum of the 10 stations in lot-map's order.
- `claude/live/Classifier`: a Java port of `classify` and `classifyBash` from lot-map `hooks/map.ts`. It
  includes `FILE_WORDS`, `NEUTRAL_WORDS`, `NET_WORDS`, `NET_SUBCOMMANDS`, the `$(…)` deep split, the memory
  path `/.claude/projects/*/memory/`, the MCP rules (`claude-in-chrome` → Browser, other servers → Web) and the
  labels (`lastTwo(path)`, the URL host, the Bash `description`). The file header carries the MIT notice and a
  link to the source.
- `LiveBoard` stores the station and label of each entry.

Done when:
- `ClassifierTest` covers: `Read ~/.claude/projects/x/memory/a.md` → Memory; `Read src/A.java` → Files with the
  label `src/A.java`; `sed -i …` and `find … -delete` → Files; `curl …`, `git push` and `echo $(gh pr list)` → Web;
  `python -c "…"` → Shell; `Agent` → Agents; `Skill` → Skills with the skill name; `mcp__claude-in-chrome__navigate`
  → Browser; `mcp__exa__web_search_exa` → Web; `AskUserQuestion` → You.
- `./gradlew test` is green.

## Stage 3 — The panel

- `session/LiveMapPanel` is a JavaFX `Canvas`, about 460×430 and scaled to the panel width, with the feed list
  below it.
  - The map: the 10 stations on an ellipse around the centre. A pulse flies out on start (800 ms) and back
    on end; it is red on an error. Spokes grow thicker with the count. The station shows `×N` while N calls
    run, and a red dot with a count while it has faults. The context ring turns amber at 70 % and red at 90 %.
  - The feed: the last 16 rows (`●` running, `·` done, `✕` failed); runs of ok calls at one station fold into
    `+N`.
- It follows the selected tab. A shell tab with no feed shows a short empty state.
- An `AnimationTimer` runs only while the panel is visible and something is moving. Otherwise it stops.
- `Shortcut.LIVE_MAP(KeyCode.L, "live map")` toggles it. The right slot holds a `VBox` with the agents panel
  and the live map when both are on.
- The `general.showLiveMap` setting (default off) is read at start-up. Add a README key-table row.

Done when:
- `LiveMapPanelE2ETest` (copied from `AgentsPanelE2ETest`, with a fake feed) checks the following. Pre events
  for 3 Bash calls → the Shell station shows `×3` and the feed has 3 `●` rows. A failure → a `✕` row and a
  fault dot on that station. Switching tabs shows the board of the other tab.
- `ShortcutTest` and `SettingsSearchTest` are green, and the README has the Ctrl+Shift+L row.
- `./gradlew build` is green.
- Manual check: `./run.sh ~/Documents/Tools/fabric-manager`, open a Claude tab, press Ctrl+Shift+L, ask
  "read README.md and run ls". Files and Shell light up, and two rows appear.

## Stage 4 — Model steps, route and clocks (optional)

- Model pulses: each new assistant message id from `TranscriptUsage.refresh()` lights Model. A change of
  model gives a `◆ opus 5.5 → sonnet 5.5` row.
- The route line through the last 7 stations visited (Model is left out), and the clock hands on calls that
  run longer than a few seconds (1 min / 10 min).

Done when:
- `LiveBoardTest` covers a model switch row and the route order.
- The E2E test checks that a long call shows a clock on its station.
- `./gradlew build` is green.
