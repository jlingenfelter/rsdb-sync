package gg.rsdb.sync;

import net.runelite.api.Client;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;

/**
 * The current slayer task, read from varps and the game's slayer task tables the way
 * RuneLite's Slayer plugin does. Runs on the client thread (reads only).
 */
class SlayerReader
{
	/** From [proc,helper_slayer_current_assignment]: task id 98 means a boss task. */
	private static final int BOSS_TASK = 98;
	private static final int KRYSTILIA = 7;
	private static final int MORTIMER = 10;

	private final Client client;

	SlayerReader(Client client)
	{
		this.client = client;
	}

	static boolean isSlayerVar(int varpId, int varbitId)
	{
		return varpId == VarPlayerID.SLAYER_COUNT || varpId == VarPlayerID.SLAYER_AREA || varpId == VarPlayerID.SLAYER_TARGET
			|| varpId == VarPlayerID.SLAYER_COUNT_ORIGINAL || varpId == VarPlayerID.SLAYER_MORTIMER_TASKS_COMPLETED
			|| varbitId == VarbitID.SLAYER_TARGET_BOSSID || varbitId == VarbitID.SLAYER_MODIFIER_ID
			|| varbitId == VarbitID.SLAYER_MODIFIER_VALUE || varbitId == VarbitID.SLAYER_MODIFIER_NEGATIVE
			|| varbitId == VarbitID.SLAYER_POINTS || varbitId == VarbitID.SLAYER_TASKS_COMPLETED
			|| varbitId == VarbitID.SLAYER_WILDERNESS_TASKS_COMPLETED || varbitId == VarbitID.SLAYER_MASTER;
	}

	/** The task now, or null when the game tables could not be read yet. */
	SyncPayload.Slayer read(long now)
	{
		int points = client.getVarbitValue(VarbitID.SLAYER_POINTS);
		int streak = streak();
		int amount = client.getVarpValue(VarPlayerID.SLAYER_COUNT);
		if (amount <= 0)
		{
			return new SyncPayload.Slayer(now, null, null, 0, null, points, streak);
		}

		int taskId = client.getVarpValue(VarPlayerID.SLAYER_TARGET);
		int taskRow;
		if (taskId == BOSS_TASK)
		{
			var bossRows = client.getDBRowsByValue(DBTableID.SlayerTaskSublist.ID, DBTableID.SlayerTaskSublist.COL_TASK_SUBTABLE_ID, 0,
				client.getVarbitValue(VarbitID.SLAYER_TARGET_BOSSID));
			if (bossRows.isEmpty())
			{
				return null;
			}
			taskRow = (Integer) client.getDBTableField(bossRows.get(0), DBTableID.SlayerTaskSublist.COL_TASK, 0)[0];
		}
		else
		{
			var taskRows = client.getDBRowsByValue(DBTableID.SlayerTask.ID, DBTableID.SlayerTask.COL_ID, 0, taskId);
			if (taskRows.isEmpty())
			{
				return null;
			}
			taskRow = taskRows.get(0);
		}
		String task = (String) client.getDBTableField(taskRow, DBTableID.SlayerTask.COL_NAME_UPPERCASE, 0)[0];

		String location = null;
		int areaId = client.getVarpValue(VarPlayerID.SLAYER_AREA);
		if (areaId > 0)
		{
			var areaRows = client.getDBRowsByValue(DBTableID.SlayerArea.ID, DBTableID.SlayerArea.COL_AREA_ID, 0, areaId);
			if (!areaRows.isEmpty())
			{
				location = (String) client.getDBTableField(areaRows.get(0), DBTableID.SlayerArea.COL_AREA_NAME_IN_HELPER, 0)[0];
			}
		}

		int initial = client.getVarpValue(VarPlayerID.SLAYER_COUNT_ORIGINAL);
		if (client.getVarbitValue(VarbitID.SLAYER_MODIFIER_ID) == 2)
		{
			int modifier = client.getVarbitValue(VarbitID.SLAYER_MODIFIER_VALUE);
			initial += client.getVarbitValue(VarbitID.SLAYER_MODIFIER_NEGATIVE) == 1 ? -modifier : modifier;
		}
		return new SyncPayload.Slayer(now, Loot.clean(task, 64), Loot.clean(location, 64), amount, initial > 0 ? initial : null, points, streak);
	}

	private int streak()
	{
		switch (client.getVarbitValue(VarbitID.SLAYER_MASTER))
		{
			case KRYSTILIA:
				return client.getVarbitValue(VarbitID.SLAYER_WILDERNESS_TASKS_COMPLETED);
			case MORTIMER:
				return client.getVarpValue(VarPlayerID.SLAYER_MORTIMER_TASKS_COMPLETED);
			default:
				return client.getVarbitValue(VarbitID.SLAYER_TASKS_COMPLETED);
		}
	}
}
