package gg.rsdb.sync;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;

@ConfigGroup(RsdbSyncConfig.GROUP)
public interface RsdbSyncConfig extends Config
{
	String GROUP = "rsdbsync";
	String LINK_CODE = "linkCode";
	String THIRD_PARTY_WARNING = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers";

	@ConfigItem(
		keyName = LINK_CODE,
		name = "Link code",
		description = "Paste the link code from the RSDB app. Nothing is sent to rsdb.gg until a code is set; clear it to stop sending.",
		secret = true,
		warning = THIRD_PARTY_WARNING + ". With a link code set, this plugin sends the data chosen below to rsdb.gg. See rsdb.gg/osrs/rsdb-plugin.",
		position = 0
	)
	default String linkCode()
	{
		return "";
	}

	@ConfigSection(
		name = "Data sent to rsdb.gg",
		description = "Only sent while a link code is set. See rsdb.gg/osrs/rsdb-plugin for exactly what each one sends.",
		position = 1
	)
	String dataSection = "data";

	@ConfigItem(keyName = "syncDrops", name = "Drops", description = "Items from NPC kills and loot events (chests, minigame rewards).", section = dataSection, position = 2)
	default boolean syncDrops()
	{
		return true;
	}

	@ConfigItem(keyName = "syncBank", name = "Bank", description = "Item ids and quantities in your bank, a few seconds after it is opened or changes.", section = dataSection, position = 3)
	default boolean syncBank()
	{
		return true;
	}

	@ConfigItem(keyName = "syncFarming", name = "Farming and bird houses", description = "What is planted in each patch you visit, its stage and when it is ready.", section = dataSection, position = 4)
	default boolean syncFarming()
	{
		return true;
	}

	@ConfigItem(keyName = "syncSlayer", name = "Slayer", description = "Your current task, amount left, slayer points and task streak.", section = dataSection, position = 5)
	default boolean syncSlayer()
	{
		return true;
	}

	@ConfigItem(keyName = "syncQuests", name = "Quests and skills", description = "Quest states and skill XP, read once after you log in.", section = dataSection, position = 6)
	default boolean syncQuests()
	{
		return true;
	}
}
