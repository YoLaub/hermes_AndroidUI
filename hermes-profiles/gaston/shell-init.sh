# Sourced by Hermes before Gaston's terminal snapshot (terminal.shell_init_files).
# Puts the profile-local tools (GitHub CLI included) on PATH and points gh at its own
# credential store in the profile. Hermes scrubs GITHUB_TOKEN from the terminal
# environment, so gh authenticates from that store (written once by `gh auth login`),
# and git over HTTPS borrows gh's credentials. No secret is read here.
GASTON_DIR=/home/hermeswebui/.hermes/profiles/gaston
export PATH="$GASTON_DIR/bin:$GASTON_DIR/tools/nano/usr/bin:$HOME/.local/bin:$GASTON_DIR/npm-global/bin:$GASTON_DIR/node/bin:$PATH"
export GH_CONFIG_DIR="$GASTON_DIR/.config/gh"
export GIT_CONFIG_COUNT=1
export GIT_CONFIG_KEY_0="credential.https://github.com.helper"
export GIT_CONFIG_VALUE_0="!$GASTON_DIR/bin/gh auth git-credential"
