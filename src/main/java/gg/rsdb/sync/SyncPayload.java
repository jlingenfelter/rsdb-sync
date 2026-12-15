package gg.rsdb.sync;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * The JSON body of POST https://rsdb.gg/api/v1/sync (payload v1). Null fields are left out.
 * All times are milliseconds since the epoch.
 */
@SuppressWarnings({"unused", "FieldMayBeFinal"})
public class SyncPayload
{
	public int v = 1;
	public String player;
	public List<Drop> drops;
	public Bank bank;
	public Farming farming;
	public Slayer slayer;
	public Quests quests;
	public Skills skills;

	boolean isEmpty()
	{
		return (drops == null || drops.isEmpty()) && bank == null && farming == null && slayer == null && quests == null && skills == null;
	}

	@AllArgsConstructor
	@EqualsAndHashCode
	public static class Item
	{
		public int id;
		public int qty;
	}

	@AllArgsConstructor
	public static class Drop
	{
		/** Made by the plugin so a retried batch is stored once. */
		public String id;
		public long at;
		public String source;
		/** npc, event, pickpocket or other */
		public String sourceType;
		public Integer combatLevel;
		public List<Item> items;
	}

	@AllArgsConstructor
	@EqualsAndHashCode(exclude = "at")
	public static class Bank
	{
		public long at;
		public List<Item> items;
	}

	@AllArgsConstructor
	public static class Farming
	{
		public long at;
		public List<Patch> patches = new ArrayList<>();
	}

	@AllArgsConstructor
	@NoArgsConstructor
	@EqualsAndHashCode(exclude = {"observedAt", "readyAt"})
	public static class Patch
	{
		/** farming.<region id>.<varbit> or birdhouse.<space> */
		public String key;
		/** allotment, flower, herb, tree, fruit_tree, hops, bush, grape, special or birdhouse */
		public String type;
		public String location;
		public String name;
		public String crop;
		/** growing, harvestable, diseased, dead, empty, filling or unknown */
		public String state;
		public Integer stage;
		public Integer stages;
		public long observedAt;
		public Long readyAt;
	}

	@AllArgsConstructor
	@EqualsAndHashCode(exclude = "at")
	public static class Slayer
	{
		public long at;
		public String task;
		public String location;
		public int remaining;
		public Integer initial;
		public Integer points;
		public Integer streak;
	}

	@AllArgsConstructor
	public static class Quests
	{
		public long at;
		public List<QuestState> states;
	}

	@AllArgsConstructor
	public static class QuestState
	{
		public String name;
		/** not_started, in_progress or finished */
		public String state;
	}

	@AllArgsConstructor
	public static class Skills
	{
		public long at;
		public Map<String, Integer> xp = new LinkedHashMap<>();
	}
}
