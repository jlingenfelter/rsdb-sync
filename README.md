# RSDB Sync

Sends your Old School RuneScape data to [rsdb.gg](https://rsdb.gg) so the RSDB companion app can show it:
drops, bank value, farming and bird house timers, your slayer task, quests and skill XP.

**This plugin sends data to a third-party server (rsdb.gg), not controlled or verified by the RuneLite developers.
That server sees your IP address.** It sends nothing until you paste a link code from the RSDB app into the plugin's
settings. Clearing the code stops all sending at once.

## Setup

1. In the RSDB app, open the RuneLite link screen and copy the link code.
2. In RuneLite, open the RSDB Sync settings and paste it into **Link code**.
3. Log in. Your data appears in the app within a few seconds.

## What is sent

Each kind has its own switch under *Data sent to rsdb.gg*:

| Switch | What is sent | When |
| --- | --- | --- |
| Drops | Items and quantities from NPC kills and loot events (chests, minigame rewards, pickpocketing), the NPC or event name, combat level, time. Loot from other players is never sent. Loot events other than NPC kills need RuneLite's Loot Tracker plugin to be on. | As they happen, batched |
| Bank | Item ids and quantities (placeholders left out) | When the bank is opened or changes, coalesced |
| Farming and bird houses | Crop, growth stage and estimated ready time for each patch you visit; bird house type and ready time | When a patch or bird house changes, or every 5 minutes while you are near it |
| Slayer | Task, location, amount left and assigned, slayer points, task streak | When any of these change |
| Quests and skills | Each quest's state and your XP in each skill | Once after login |

Your in-game display name is sent with each batch. Nothing is sent from Leagues, Deadman or other non-standard worlds.
Full privacy note: https://rsdb.gg/osrs/rsdb-plugin

## How it works

- Game events are read on the client thread into a pending batch; nothing else happens there.
- Every 10 seconds the batch is sent as one small JSON request (`POST https://rsdb.gg/api/v1/sync`) on OkHttp's
  threads. Failures retry with exponential backoff (5 s up to 10 minutes) and respect `Retry-After`.
- If rsdb.gg does not recognise the code (revoked or expired), the plugin stops sending and says so in the chat box
  until you paste a new one.
- Farming and bird house tracking reuse the approach and patch tables of RuneLite's Time Tracking plugin
  (copied under BSD-2 in `src/main/java/gg/rsdb/sync/farming` and `hunter`).

## Data on rsdb.gg

Revoking the code in the app deletes it and everything synced under it. A code that has not synced for 90 days is
deleted automatically with all its data.

## Building

```bash
./gradlew build
```

Needs Java 11 or later. `./gradlew run` starts a development RuneLite client with the plugin loaded.

## License

BSD 2-Clause. See [LICENSE](LICENSE).
