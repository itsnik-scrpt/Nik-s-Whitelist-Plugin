<div align="center">
  <h1>Nik's Whitelist Plugin</h1>
  <p>
    <strong>Version:</strong> 4.0 &nbsp; | &nbsp; <strong>Command:</strong> <code>/nwl</code> &nbsp; | &nbsp; <strong>Author:</strong> Nik
  </p>
  <p>
    <img src="https://img.shields.io/badge/Platform-Paper-gold?style=for-the-badge" alt="Paper Support" />
    <img src="https://img.shields.io/badge/AuthMe-Compatible-blue?style=for-the-badge" alt="AuthMe" />
    <img src="https://img.shields.io/badge/Floodgate-Compatible-success?style=for-the-badge" alt="Floodgate" />
    <img src="https://img.shields.io/badge/License-MIT-green?style=for-the-badge" alt="License" />
    <a href="https://github.com/itsnik-scrpt/Nik-s-Whitelist-Plugin/stargazers"><img src="https://img.shields.io/github/stars/itsnik-scrpt/Nik-s-Whitelist-Plugin?style=for-the-badge&logo=github&color=ffb703" alt="Stars" /></a>
    <img src="https://img.shields.io/github/last-commit/itsnik-scrpt/Nik-s-Whitelist-Plugin?style=for-the-badge&color=7048e8" alt="Last commit" />
  </p>
  <p><em>A focused authentication and whitelist solution for Paper servers.</em></p>
</div>

---

## Overview

**Nik's Whitelist Plugin** blends protocol-level premium verification with an administrator-controlled whitelist for cracked players. It streamlines access control while preserving compatibility with **AuthMe** and **Floodgate** when available.

## Core Features

- **Premium Auto-Login:** Verifies premium accounts at the protocol level and optionally auto-registers/logs players into `AuthMe`.
- **Cracked Whitelist:** Requires non-premium players to be added to the plugin whitelist before joining.
- **Bedrock Support (Optional):** Detects `Floodgate`/`Geyser` players and treats them according to your configured rules.
- **Caching:** Reduces external lookups by caching Mojang API results.
- **Lightweight Integration:** Minimal configuration and a single primary command for administration.

## How It Works

On player login, the plugin intercepts the initial protocol handshake (when **PacketEvents** is present) to verify premium ownership. 
- **Premium:** Verified players may be auto-logged into `AuthMe`. 
- **Cracked:** Players who cannot be verified are evaluated against the plugin whitelist and allowed *only* if explicitly added.

## Quick Configuration Notes

- **Primary Config:** `config.yml` *(see `src/main/resources/config.yml` in the project for defaults)*.
- **Whitelist File:** `plugins/NikWhitelist/whitelist.yml` — stores whitelisted players and `force-cracked` flags.
- **Key Settings:** `debug`, `premium.cache-hours`, `premium.api-timeout`, `bedrock.prefix`.

## Commands

| Command | Description |
| :--- | :--- |
| `/nwl add <player>` | Add a player to the whitelist and mark as forced-cracked. |
| `/nwl remove <player>` | Remove a player from the whitelist. |
| `/nwl list` | Show all whitelisted players. |
| `/nwl check <player>` | Query premium status and UUID. |
| `/nwl reload` | Reload plugin configuration and caches. |
| `/nwl status` | Show plugin status and internal counts. |

## Permissions

- `nwlwhitelist.admin` — Full access to all commands and configuration actions.

## Support & Contribution

If you run into issues or want to contribute, please open an **Issue** or a **Pull Request** in the repository. 
> **Note:** Please include your server version, installed auth/forwarding plugins (AuthMe, PacketEvents, Floodgate), and a brief description of the problem.

## License

This project is licensed under the **MIT License** — see the `LICENSE` file for full terms.
