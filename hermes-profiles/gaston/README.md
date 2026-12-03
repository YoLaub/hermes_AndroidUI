# Hermes profile: gaston (partial)

Only the files changed from this repo are kept here; the rest of the profile lives on the VPS.

- `shell-init.sh`: listed in `terminal.shell_init_files`. Puts `profiles/gaston/bin` (GitHub CLI)
  on PATH, points `GH_CONFIG_DIR` at `profiles/gaston/.config/gh`, and makes git over HTTPS use
  `gh auth git-credential`.

Why: Hermes scrubs `GITHUB_TOKEN` from terminal subprocesses and refuses to pass it through
`terminal.env_passthrough` (it is also a model-provider credential, GHSA-rhgp-j443-p4rf).
So gh authenticates from its own store, logged in once by hand with
`GH_CONFIG_DIR=... gh auth login` as uid 1000. Account: Gaston's own GitHub bot account.
