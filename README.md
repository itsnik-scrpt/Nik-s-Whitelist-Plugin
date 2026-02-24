<div align="center">
  <h1>Nik's Whitelist Plugin</h1>
  <p><strong>Version:</strong> 4.0 &nbsp; | &nbsp; <strong>Command:</strong> /nwl &nbsp; | &nbsp; <strong>Author:</strong> Nik</p>
</div>

Nik's Whitelist Plugin is a focused authentication and whitelist solution for Paper servers. It blends protocol-level premium verification with an administrator-controlled whitelist for cracked players, streamlining access control while preserving compatibility with AuthMe and Floodgate when available.

## Core Features

- Premium auto-login: verifies premium accounts at the protocol level and optionally auto-registers/logs players into `AuthMe`.
- Cracked whitelist: require non-premium players to be added to the plugin whitelist before joining.
- Bedrock support (optional): detects Floodgate/Geyser players and treats them according to configured rules.
- Caching: reduces external lookups by caching Mojang API results.
- Lightweight integration: minimal configuration and a single primary command for administration.

## How It Works (short)

On player login the plugin intercepts the initial protocol handshake (when PacketEvents is present) to verify premium ownership. Verified premium players may be auto-logged into `AuthMe`. Players who cannot be verified are evaluated against the plugin whitelist and allowed only if explicitly added.

## Quick Configuration Notes

- Primary config file: `config.yml` (see `src/main/resources/config.yml` in the project for defaults).
- Whitelist file: `plugins/NikWhitelist/whitelist.yml` — stores whitelisted players and `force-cracked` flags.
- Key settings: `debug`, `premium.cache-hours`, `premium.api-timeout`, `bedrock.prefix`.

## Commands

- `/nwl add <player>` — Add a player to the plugin whitelist and mark as forced-cracked.
- `/nwl remove <player>` — Remove a player from the whitelist.
- `/nwl list` — Show whitelisted players.
- `/nwl check <player>` — Query premium status and UUID.
- `/nwl reload` — Reload plugin configuration and caches.
- `/nwl status` — Show plugin status and internal counts.

## Permissions

- `nwlwhitelist.admin` — full access to all commands and configuration actions.

## Support & Contribution

If you run into issues or want to contribute, please open an issue or a pull request in the repository. Include server version, installed auth/forwarding plugins (AuthMe, PacketEvents, Floodgate), and a brief description of the problem.

## License

This project is licensed under the MIT License — see the `LICENSE` file for full terms.
