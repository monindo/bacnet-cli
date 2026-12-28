# Install agent skills

An agent skill is a set of instructions that an AI coding agent reads when a task needs it. The `bacnet` command
ships seven skills:

- `bacnet-cli`: how to use the command, its names and its exit codes, and the safety rules for an agent;
- `bacnet-troubleshoot`: how to find why a device does not answer;
- `bacnet-serve`: how to write and test a `serve` configuration that publishes values from scripts;
- `bacnet-survey`: how to survey a site and write the report;
- `bacnet-commissioning`: how to write and run a checkout plan;
- `bacnet-ede`: how to export, check and compare EDE files;
- `bacnet-report-anomaly`: how to collect the evidence of a protocol problem.

The skills have the same version as the command. They are under the MIT-0 licence: you can copy them into any
project.

## See the skills

```
bacnet skills list
bacnet skills show bacnet-cli
```

## Install them in a project

1. Go into the project directory. The command finds the project root: the nearest directory with `.git`.
2. See what the command will write:

```
bacnet --dry-run skills install
```

3. Install the skills. The command looks for the agents in use in the project (`.claude`, `.agents`, `.github`,
   `.gemini`, `.codex` or `.cursor`) and asks for each one:

```
bacnet skills install
```

```
Install the skills for claude in /home/user/project/.claude/skills? [yes/no] yes
claude, project: /home/user/project/.claude/skills
RESULT   FILE
written  bacnet-cli/SKILL.md
...
```

With no terminal, such as in a script, choose the agent with `--agent`, or give `--yes` for every agent found.

## Choose the agent and the scope

- `--agent claude` writes to `.claude/skills`, for Claude Code.
- `--agent generic` writes to `.agents/skills`, which several other agents read.
- `--scope user` installs in your home directory, for every project.
- `--dir DIR` installs in any skills directory.

```
bacnet skills install --agent claude --scope user
```

## Update them after a new version

```
bacnet skills update
```

The command replaces only the files that it installed and that you did not change. It keeps a file that you
changed, shows it as `kept-changed`, and exits with code 6. To replace it too, give `--force`.

## Remove them

```
bacnet skills remove
```

The command deletes only the files that it installed. It keeps a file that you changed, unless you give `--force`.
It never touches other files of the directory.

## Related pages

- What the skills contain, the directories and the manifest: [Skills](../reference/skills.md).
- What an agent may do with the command: [Safety rules](../explanation/safety.md).
