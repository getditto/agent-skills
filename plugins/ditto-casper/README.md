# ditto-casper (Claude Code plugin wrapper)

This directory exists only to satisfy the Claude Code plugin/marketplace
layout — the skill content lives once, canonically, in the repo-root
[`skills/use-casper-gateway/`](../../skills/use-casper-gateway/) directory.

The wrapper symlinks **only the skill this plugin ships**, so installing
`ditto-casper` gives you the use-casper-gateway skill and nothing else.

| Item | Where |
|---|---|
| Skill (use-casper-gateway) | [`skills/use-casper-gateway/SKILL.md`](../../skills/use-casper-gateway/SKILL.md) |
| Human-facing docs | [`skills/use-casper-gateway/README.md`](../../skills/use-casper-gateway/README.md) |

Do not add skill content here. See [`CONTRIBUTING.md`](../../CONTRIBUTING.md)
for how skills are packaged per tool.

> Casper is an internal Ditto service. This wrapper should be considered for
> removal before the repository is published for customer use.
