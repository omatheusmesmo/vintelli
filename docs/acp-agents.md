# ACP agents

Vintelli hosts agents through the official ACP Java SDK over stdio. The agent
catalog is on by default: **ACP Agents** (`Alt+8`) lists the presets below and
whether each executable is on the `PATH`. An agent process starts only when a
conversation opens with it. Install and authenticate the agents you want to
use; Vintelli does not install packages or start an agent while checking
availability. Set `vintelli.acp.enabled=false` to hide every agent.

| Agent id | Process | Installation |
|---|---|---|
| `opencode` | `opencode acp` | Follow [OpenCode installation](https://opencode.ai/docs/) and its [ACP guide](https://docs.dev.opencode.ai/docs/acp/). |
| `claude` | `claude-agent-acp` | `npm install -g @agentclientprotocol/claude-agent-acp`; follow the [adapter setup](https://github.com/agentclientprotocol/claude-agent-acp) for authentication and prerequisites. |
| `pi` | `pi-acp` | `npm install -g pi-acp`; install and configure `pi` as described by the [adapter](https://github.com/svkozak/pi-acp). |

The adapters must be on the `PATH` inherited by Vintelli. Availability means
the executable was found; authentication, credentials and provider connectivity
are checked by the agent when it starts. Restart Vintelli after installing an
executable or changing `PATH`.

An unavailable agent shows one hint after its name in the picker:

- `not on PATH`: the executable was not found on the `PATH` inherited by Vintelli.
- `disabled`: `vintelli.acp.enabled` is `false`, so no agent starts.
- `login needed`: the agent answered that authentication is required when a
  conversation tried to start.
- `handshake failed: <first line>`: the agent refused the protocol handshake or
  the session start, and the hint shows the first line of its error.

The last two come from a start that already failed in this run, so they stay
until Vintelli restarts. Log in or fix the agent, then restart Vintelli. Ready
agents show no hint.

## Configure

Both properties have defaults, so the presets work without configuration. Set
them in application properties (use `%dev.` when configuring dev mode):

```properties
vintelli.acp.enabled=true
vintelli.acp.default-agent=opencode
```

`vintelli.acp.enabled` defaults to `true`; `false` hides every agent.
`vintelli.acp.default-agent` defaults to `opencode`. When that agent is
unavailable and another agent is available, the first available agent in
alphabetical order of its id becomes the default. The configured default is
kept whenever it is available or when no agent is.

The built-in presets provide the names, commands and arguments in the table.
Override them or add another named agent with the same property structure:

```properties
vintelli.acp.agents.local.name=Local ACP agent
vintelli.acp.agents.local.command=/absolute/path/to/agent
vintelli.acp.agents.local.args=acp,--model,example
```

For an older Claude adapter installation, set
`vintelli.acp.agents.claude.command=claude-code-acp` instead. The upstream
adapter was renamed; the agent id in Vintelli remains `claude`.

Arguments use SmallRye Config list syntax. Each list item becomes one process
argument; commands are executable names or paths, never shell command lines.
Do not put credentials in these properties. Agents use their own authentication
and credential stores.

The older `vintelli.acp.probe.enabled`, `vintelli.acp.probe.agent-command` and
`vintelli.acp.probe.agent-args` settings still expose a `configured` agent.
It is the default only when the probe is enabled and `vintelli.acp.enabled` is
set to `false`; with the catalog on, the default follows the rule above. Enabling
production agents does not enable the HTTP probe endpoints.

## Choose an agent

Open **ACP Agents** with `Alt+8`. Press Enter or `Ctrl+N` to choose an agent.
Use Up/Down and Enter, or click a row. The picker shows unavailable agents
with their hint, and the selected agent's reason. Enter on an unavailable agent
starts nothing: it shows the next step, which names this page, below the
picker. Escape returns to the current conversation.
`Ctrl+O` on the picker lists the selected agent's earlier sessions (see
[Earlier sessions](#earlier-sessions)).
Each new conversation uses its own agent process and its tab shows the agent
name. Existing conversations keep their agent when you open another one.

Type a prompt and press Enter to send it. `Shift+Enter` inserts a newline,
`Ctrl+C` cancels an active turn, and `Ctrl+W` closes the conversation.

The prompt is a bordered input box at the bottom of the panel, drawn in the
`#acp-input` theme rule. Its rows never share the panel's bottom border. An
empty box shows `Message <agent> (Enter sends, Shift+Enter adds a line)` in
dimmed text, and typing replaces the hint. The pane header above the tabs names
the agent and the session number of the active tab, such as
`Configured agent 1 · ACP Agents`.
Permission requests wait for an explicit choice in the TUI.

Agent thoughts render as a dimmed block collapsed to one line. `Ctrl+R`
expands or collapses the latest thought, and a click on a thought's heading
toggles that one. The agent's plan is one checklist that updates in place, and
a user prompt replayed from a stored session renders like a typed one.

Type `/` as the first character of the prompt to open the agent's slash
commands. The list narrows to the names that start with what you type after
the slash, ignoring case. Up and Down move through it, Enter or Tab inserts
`/name ` into the prompt, and Escape closes it. While the list is open, Enter
inserts the command instead of sending the prompt. An agent without commands
shows no list, and `/` is ordinary text. A new command list from the agent
replaces the one shown.

When the agent offers session modes, the tab row shows `Mode: <name>` for the
current conversation. `Shift+Tab` in the prompt asks the agent to switch to the
next mode it offers. The label changes when the agent confirms the switch with
a `current_mode_update`, and the agent may also switch modes on its own. An
agent without modes shows no label, and `Shift+Tab` keeps its usual focus
movement.

The same catalog is available headlessly:

```bash
vintelli agents list
vintelli agents prompt --agent=opencode 'Explain this project'
```

Without `--agent`, the prompt command uses the configured default. The one-shot
command declines ACP permission requests because it has no interactive
permission chooser. For interactive approval, use the TUI.

## Earlier sessions

The chat service can list the sessions an agent stored for the project and
reopen one. Listing needs the agent to advertise both `sessionCapabilities.list`
and `loadSession`, because the TUI reopens what it lists. An agent without
either is refused with a clear error, and no session is registered. A loaded
session replays its history through the same updates as a live turn, and then
accepts prompts like any other session.

In **ACP Agents**, `Ctrl+O` on the agent picker, or a click on its **Earlier
sessions** row, lists the selected agent's stored sessions for the project,
newest first, with each title and last activity. Up and Down move through the
list. Enter, or a click, reopens the selected session in a new conversation
tab: the replayed history fills the transcript, and the tab then accepts
prompts. Escape returns to the picker. The list shows a loading line while it
loads, and a failure shows an error line in its place. A session shows
`Opening session…` until its replay ends, and a failed reopen removes its tab
and shows the error in the list.

An agent that does not advertise both capabilities shows its row as unavailable
with the reason, and Enter starts nothing. An agent that is not ready shows its
own reason the same way. With one configured agent, `Ctrl+O` lists that agent's
sessions directly, and Escape returns to its picker.

## Context attachments

A prompt can carry files and line ranges as context:

- `Ctrl+Alt+A` in the editor, the Edit menu entry Add to Agent Context and the
  command palette add the active file, or the selected lines, to the next prompt
  of the ACP Agents conversation. The window opens when it is hidden. Chips show
  above the prompt input, such as `[Main.java:3-7]`. Backspace on an empty input
  removes the last chip, and Enter sends the chips with the text.
- Typing `@` at the start of a word lists project files through the Go to File
  matcher. Enter or Tab attaches the selected file, and Escape closes the list.
- Each chip is sent as a content block. When the agent advertises
  `promptCapabilities.embeddedContext`, the block is an embedded `resource` with
  the text. Otherwise it is a `resource_link` that names the file by its
  `file://` URI, with `#L<start>-<end>` for a line range. An editor chip sends
  the buffer text, so unsaved edits reach the agent. An `@` file sends its text
  from disk when the block is embedded.

## File system and terminals

Every chat session advertises file and terminal access to its agent. Each
session has its own file workspace and terminal registry, both rooted at the
project root (`vintelli.local.project-root`):

- `fs/read_text_file` and `fs/write_text_file` resolve relative paths against
  the project root. A path outside the root is refused, including a path that
  reaches outside through a symbolic link.
- `terminal/*` runs each command as a child process with its working directory
  inside the project root. The child inherits only a short list of environment
  variables from Vintelli.
- Closing the session, or shutting the chat service down, kills the session's
  running terminals and releases them.

Reads and writes go to disk. The agent does not see unsaved editor buffers yet,
and a write does not update a file that is open in the editor. Vintelli does not
gate these calls itself: the agent asks for each permission through
`session/request_permission`, and the TUI shows that request for an explicit
choice.

## Agent changes

Each session keeps the files its agent wrote, in memory. The first write of a
file keeps the content it had before, so a file the agent created is removed on
revert. Later writes update the agent's content, the tool call that announced
the edit and the turn. Nothing is read from Git, so this works outside a
repository.

The changes section of the ACP Agents window (`Ctrl+L`) lists the files with
`+added -removed`, the turn (`t2`) and a `*` when the file changed after the
agent wrote it. While the list has focus, `Up` and `Down` move the selection,
`Enter` opens the diff against the content before the agent's write, and `Esc`
returns to the transcript. `Ctrl+K` keeps the selected file, `Ctrl+U` reverts it,
`Ctrl+E` reverts every listed file and `Alt+E` reverts the files whose last write
belongs to the latest turn. A file edited by hand asks for `Enter` before it is
reverted, and several files waiting for the answer are confirmed together.
Clicking a completed edit card, or pressing `Ctrl+D`, opens the diff of the card's
file.

While a file has unreviewed agent changes, the editor shows them in the line
number gutter with the `agent-change` role (glyphs as in the VCS bar, which the
agent hunks replace on the same row), and the tab title carries `✦` (`+` in
ASCII mode) until the file is kept or reverted. Rollback Change undoes the agent
hunk under the caret first, comparing with the content before the agent's first
write rather than with Git, and falls back to the VCS hunk when no agent hunk
covers the caret. Clicking the bar of an agent row does not open the VCS popup.

`Alt+E` restores each file of the latest turn to its content before the agent's
first write in the session, because the snapshot is kept per session, not per
turn.

A reverted file that is open in the editor gets the restored text as one undo
step, and the buffer is dirty until it is saved. The limit is 256 KiB of bytes
per file. A file whose content before the agent's first write was larger cannot
be reverted, and a file over the limit on disk is listed without counts. A file
larger than the limit after the agent's write is always marked as edited by
hand, because its content is not read back, so reverting it asks for
confirmation.

## Validation

The packaged-runner tests select an agent backed by the ACP twin, check streamed
messages and permission handling, and reject missing executables and unknown
agent ids before opening a session. Pilot tests cover keyboard and pointer
selection, unavailable states, scrolling and resized viewports. Tests do not
require a real model subscription or external agent installation.

Configuration follows the [Quarkus Config Mapping guide](https://quarkus.io/guides/config-mappings).
