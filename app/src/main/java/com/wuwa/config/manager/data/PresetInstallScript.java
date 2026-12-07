package com.wuwa.config.manager.data;

import com.wuwa.config.manager.privilege.ShellEscaper;

/** Installs the same launch file from both actions and rolls back a failed preset replacement. */
final class PresetInstallScript {
    private PresetInstallScript() {}

    static String build(String gamePackage, String sourceDirectory,
                        String configDirectory, String clientDirectory) {
        StringBuilder script = new StringBuilder()
                .append("GAME_PACKAGE=").append(ShellEscaper.quote(gamePackage)).append('\n')
                .append("SOURCE=").append(ShellEscaper.quote(sourceDirectory)).append('\n')
                .append("CLIENT=").append(ShellEscaper.quote(clientDirectory)).append('\n')
                .append("[ -d \"$CLIENT\" ] && [ ! -L \"$CLIENT\" ] || ")
                .append("{ echo WUWA_CLIENT_MISSING >&2; exit 40; }\n");
        if (configDirectory != null) {
            script.append("TARGET=").append(ShellEscaper.quote(configDirectory)).append('\n')
                    .append("[ -d \"$TARGET\" ] && [ ! -L \"$TARGET\" ] || ")
                    .append("{ echo WUWA_TARGET_MISSING >&2; exit 40; }\n")
                    .append("set -- \"$TARGET/").append(ConfigRepository.ENGINE_FILE)
                    .append("\" \"$TARGET/").append(ConfigRepository.DEVICE_PROFILE_FILE)
                    .append("\" \"$TARGET/").append(ConfigRepository.GAME_USER_SETTINGS_FILE)
                    .append("\" \"$CLIENT/").append(ConfigRepository.COMMAND_LINE_FILE)
                    .append("\"\n");
        } else {
            script.append("set -- \"$CLIENT/").append(ConfigRepository.COMMAND_LINE_FILE)
                    .append("\"\n");
        }
        return script.append(INSTALL).toString();
    }

    private static final String INSTALL = """
            fail() {
              echo "$1:$2" >&2
              exit 45
            }

            # Status 2 means the ROM did not report usable metadata.
            readable_for_game() {
              local owner mode
              owner=$(stat -c '%u' "$1" 2>/dev/null) || return 2
              mode=$(stat -c '%a' "$1" 2>/dev/null) || return 2
              case "$owner" in ''|*[!0-9]*) return 2 ;; esac
              case "$mode" in ''|*[!0-7]*) return 2 ;; esac
              if [ -n "$GAME_UID" ] && [ "$owner" = "$GAME_UID" ]; then
                [ $((0$mode & 0400)) -ne 0 ]
                return
              fi
              [ $((0$mode & 0004)) -ne 0 ] && return 0
              [ -n "$GAME_UID" ] || return 2
              return 1
            }

            for dest do
              name=${dest##*/}
              [ -s "$SOURCE/$name" ] || fail WUWA_PRESET_SOURCE_MISSING "$name"
              [ ! -L "$dest" ] && { [ ! -e "$dest" ] || [ -f "$dest" ]; } ||
                fail WUWA_LAUNCH_UNSAFE_PATH "$name"
            done

            GAME_OWNER=$(stat -c '%u:%g' "$CLIENT" 2>/dev/null) || GAME_OWNER=
            GAME_UID=${GAME_OWNER%%:*}
            case "$GAME_UID" in ''|0|2000|*[!0-9]*) GAME_UID= ;; esac
            if [ -z "$GAME_UID" ]; then
              GAME_UID=$(cmd package list packages -U "$GAME_PACKAGE" 2>/dev/null |
                while read -r pkg uid rest; do
                  [ "$pkg" = "package:$GAME_PACKAGE" ] || continue
                  case "$uid" in uid:*) echo "${uid#uid:}" ;; esac
                  break
                done)
              case "$GAME_UID" in ''|0|2000|*[!0-9]*) GAME_UID= ;; esac
            fi
            SHELL_UID=$(id -u)
            WORK=$(mktemp -d /data/local/tmp/wuwa_preset.XXXXXXXX) ||
              fail WUWA_PRESET_BACKUP_FAILED '临时目录'
            TOKEN=${WORK##*.}
            printf '%s\\n' "$@" > "$WORK/destinations" || {
              rm -f -- "$WORK/destinations"
              rmdir "$WORK"
              fail WUWA_PRESET_BACKUP_FAILED '临时目录'
            }

            finish() {
              local status="$1" dest name sibling failed=0
              # mksh expands an EXIT trap in the failing function's argument scope.
              while IFS= read -r dest; do
                name=${dest##*/}
                sibling="${dest%/*}/.wuwa-$TOKEN-$name"
                if [ "$status" -ne 0 ]; then
                  if [ -f "$sibling.old" ]; then
                    mv -f -- "$sibling.old" "$dest" || {
                      echo "WUWA_PRESET_ROLLBACK_FAILED:$name:$sibling.old" >&2; failed=1;
                    }
                  elif [ -f "$WORK/$name.inplace" ]; then
                    { cat "$WORK/$name.before" > "$dest" &&
                      cmp -s "$WORK/$name.before" "$dest"; } || {
                      echo "WUWA_PRESET_ROLLBACK_FAILED:$name:$WORK/$name.before" >&2; failed=1;
                    }
                  elif [ -f "$WORK/$name.created" ]; then
                    rm -f -- "$dest" || {
                      echo "WUWA_PRESET_ROLLBACK_FAILED:$name" >&2; failed=1;
                    }
                  fi
                else
                  rm -f -- "$sibling.old"
                fi
                rm -f -- "$sibling.new"
              done < "$WORK/destinations"
              if [ "$failed" -eq 0 ]; then rm -rf -- "$WORK"; fi
            }
            trap 'finish "$?"' EXIT
            trap 'exit 45' HUP INT TERM

            for dest do
              name=${dest##*/}
              src="$SOURCE/$name"
              readable_for_game "$dest"
              readability=$?
              if [ -f "$dest" ] && [ "$readability" -ne 1 ]; then
                if cmp -s "$src" "$dest"; then continue; fi
                if [ -w "$dest" ]; then
                  # Keep the game-owned inode and its permission bits on a normal update.
                  cat "$dest" > "$WORK/$name.before" && touch "$WORK/$name.inplace" ||
                    fail WUWA_PRESET_BACKUP_FAILED "$name"
                  cat "$src" > "$dest" || fail WUWA_REPLACE_FAILED "$name"
                  continue
                fi
              fi

              sibling="${dest%/*}/.wuwa-$TOKEN-$name"
              (umask 022; set -C; cat "$src" > "$sibling.new") ||
                fail WUWA_REPLACE_FAILED "$name"
              if [ "$name" = UE4CommandLine.txt ]; then
                chmod 0444 "$sibling.new" 2>/dev/null || true
              elif [ "$SHELL_UID" = 0 ] && [ -n "$GAME_UID" ] &&
                   [ "${GAME_OWNER%%:*}" = "$GAME_UID" ]; then
                if chown "$GAME_OWNER" "$sibling.new" 2>/dev/null; then
                  chmod 0660 "$sibling.new" 2>/dev/null || true
                fi
              fi
              cmp -s "$src" "$sibling.new" || fail WUWA_VERIFY_FAILED "$name"
              readable_for_game "$sibling.new" || fail WUWA_PRESET_UNREADABLE "$name"
              if [ -f "$dest" ]; then
                mv -f -- "$dest" "$sibling.old" || fail WUWA_PRESET_BACKUP_FAILED "$name"
              else
                touch "$WORK/$name.created" || fail WUWA_PRESET_BACKUP_FAILED "$name"
              fi
              mv -f -- "$sibling.new" "$dest" || fail WUWA_REPLACE_FAILED "$name"
            done

            if [ "$#" -gt 1 ]; then sleep 2; fi
            for dest do
              name=${dest##*/}
              cmp -s "$SOURCE/$name" "$dest" || fail WUWA_VERIFY_FAILED "$name"
              readable_for_game "$dest"
              case "$?" in
                1) fail WUWA_PRESET_UNREADABLE "$name" ;;
                2) echo "WUWA_PRESET_ACCESS_UNCONFIRMED:$name" >&2 ;;
              esac
            done
            exit 0
            """;
}
