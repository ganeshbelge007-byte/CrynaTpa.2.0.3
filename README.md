# CrynaTPA

A configurable teleport-request plugin for Paper servers. It includes `/tpa`, `/tpahere`, `/tpaccept`, `/tpdeny`, `/tpacancel`, `/tpatoggle`, `/tpalist`, and `/tpa reload`.

## Requirements

- Java 21 or newer (the GitHub workflow builds with JDK 25).
- Maven 3.9+.
- Paper 1.21.4+ recommended. The project compiles against Paper API 1.21.4.
- Paper is recommended because MiniMessage and Adventure APIs are provided by Paper.

> Compatibility note: the plugin uses the Paper API. It is not guaranteed to run on plain Spigot. A future Minecraft server version such as 26.3 must be tested against that server's matching API before being advertised as supported.

## Build locally

```bash
mvn clean verify
```

The output JAR is `target/CrynaTPA-1.0.0.jar`.

## GitHub Actions build (Android-friendly)

1. Create a GitHub repository named `CrynaTPA`.
2. Upload all files and folders from this project. Make sure `.github/workflows/build.yml` is included.
3. Commit the files to the `main` branch.
4. Open the repository's **Actions** tab. Select **Build CrynaTPA**.
5. Wait for the run to finish with a green check.
6. Open the successful run, scroll to **Artifacts**, and download **CrynaTPA-JAR**.
7. Extract the downloaded artifact ZIP if needed. Upload `CrynaTPA-1.0.0.jar` to your server's `plugins` folder.
8. Restart the server. Edit `plugins/CrynaTPA/config.yml` and `messages.yml`, then restart or use `/tpa reload`.

## Commands

| Command | Description |
|---|---|
| `/tpa <player>` | Request to teleport to a player |
| `/tpahere <player>` | Ask a player to teleport to you |
| `/tpaccept [player]` | Accept latest request, or one from a named player |
| `/tpdeny [player]` | Deny latest request, or one from a named player |
| `/tpacancel` | Cancel your outgoing request |
| `/tpatoggle` | Toggle incoming requests |
| `/tpalist` | List incoming requests |
| `/tpa reload` | Reload config and messages (admin) |

## Permissions

- `crynatpa.use`
- `crynatpa.tpa`
- `crynatpa.tpahere`
- `crynatpa.accept`
- `crynatpa.deny`
- `crynatpa.toggle`
- `crynatpa.admin`
- `crynatpa.bypass.cooldown`

## Configuration

All settings are in `config.yml`; all user-facing text is in `messages.yml` and uses MiniMessage formatting. Sound names must be valid Bukkit `Sound` enum names for the server version.

## Safety notes

Teleport countdowns cancel on block-position movement or damage when enabled. Destination safety checks search nearby blocks for a solid floor and two passable blocks. Requests expire automatically. Restarting the server clears in-memory requests and countdowns.
