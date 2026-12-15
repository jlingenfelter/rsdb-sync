package gg.rsdb.sync;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.runelite.client.game.ItemStack;
import net.runelite.client.util.Text;
import net.runelite.http.api.loottracker.LootRecordType;

/** Turns loot events into drops. Pure functions, so they are unit tested. */
final class Loot
{
	private Loot()
	{
	}

	/** npc, event, pickpocket or other; null for loot that must not be sent (other players). */
	static String sourceType(LootRecordType type)
	{
		if (type == null)
		{
			return "other";
		}
		switch (type)
		{
			case NPC:
				return "npc";
			case EVENT:
				return "event";
			case PICKPOCKET:
				return "pickpocket";
			case PLAYER:
				return null;
			default:
				return "other";
		}
	}

	/** Adds up stacks of the same item and leaves out empty ones. */
	static List<SyncPayload.Item> items(Collection<ItemStack> stacks)
	{
		Map<Integer, Long> byId = new LinkedHashMap<>();
		for (ItemStack s : stacks)
		{
			if (s.getId() >= 0 && s.getQuantity() > 0)
			{
				byId.merge(s.getId(), (long) s.getQuantity(), Long::sum);
			}
		}
		List<SyncPayload.Item> out = new ArrayList<>();
		for (Map.Entry<Integer, Long> e : byId.entrySet())
		{
			out.add(new SyncPayload.Item(e.getKey(), (int) Math.min(Integer.MAX_VALUE, e.getValue())));
			if (out.size() == 100)
			{
				break;
			}
		}
		return out;
	}

	/** A drop, or null when there is nothing to send. */
	static SyncPayload.Drop drop(String source, String sourceType, int combatLevel, Collection<ItemStack> stacks, long now)
	{
		String name = clean(source, 64);
		List<SyncPayload.Item> list = items(stacks);
		if (name == null || sourceType == null || list.isEmpty())
		{
			return null;
		}
		return new SyncPayload.Drop(UUID.randomUUID().toString(), now, name, sourceType, combatLevel > 0 ? combatLevel : null, list);
	}

	/** Strips tags and non-breaking spaces and trims to {@code max}; null when nothing is left. */
	static String clean(String s, int max)
	{
		if (s == null)
		{
			return null;
		}
		String t = Text.removeTags(s).replace(' ', ' ').trim();
		if (t.isEmpty())
		{
			return null;
		}
		return t.length() > max ? t.substring(0, max) : t;
	}
}
