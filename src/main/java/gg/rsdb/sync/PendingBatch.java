package gg.rsdb.sync;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What is waiting to be sent. Drops queue up (oldest are dropped past {@link #MAX_DROPS});
 * bank, slayer, quests and skills keep only the latest snapshot; farming keeps the latest
 * observation per patch. Thread-safe: the client thread adds, the sender takes.
 */
class PendingBatch
{
	static final int MAX_DROPS = 500;
	static final int DROPS_PER_REQUEST = 100;
	static final int PATCHES_PER_REQUEST = 120;

	private final Deque<SyncPayload.Drop> drops = new ArrayDeque<>();
	private final Map<String, SyncPayload.Patch> patches = new LinkedHashMap<>();
	private SyncPayload.Bank bank;
	private SyncPayload.Slayer slayer;
	private SyncPayload.Quests quests;
	private SyncPayload.Skills skills;
	private String player;

	synchronized void setPlayer(String name)
	{
		player = name;
	}

	synchronized void addDrop(SyncPayload.Drop drop)
	{
		drops.addLast(drop);
		while (drops.size() > MAX_DROPS)
		{
			drops.removeFirst();
		}
	}

	synchronized void setBank(SyncPayload.Bank b)
	{
		bank = b;
	}

	synchronized void addPatches(List<SyncPayload.Patch> list)
	{
		for (SyncPayload.Patch p : list)
		{
			patches.put(p.key, p);
		}
	}

	synchronized void setSlayer(SyncPayload.Slayer s)
	{
		slayer = s;
	}

	synchronized void setQuests(SyncPayload.Quests q)
	{
		quests = q;
	}

	synchronized void setSkills(SyncPayload.Skills s)
	{
		skills = s;
	}

	synchronized boolean isEmpty()
	{
		return drops.isEmpty() && patches.isEmpty() && bank == null && slayer == null && quests == null && skills == null;
	}

	synchronized void clear()
	{
		drops.clear();
		patches.clear();
		bank = null;
		slayer = null;
		quests = null;
		skills = null;
	}

	synchronized void clearDrops()
	{
		drops.clear();
	}

	synchronized void clearBank()
	{
		bank = null;
	}

	synchronized void clearFarming()
	{
		patches.clear();
	}

	synchronized void clearSlayer()
	{
		slayer = null;
	}

	synchronized void clearQuests()
	{
		quests = null;
		skills = null;
	}

	/** Removes and returns the next request's worth, or null when nothing is waiting. */
	synchronized SyncPayload take(long now)
	{
		if (isEmpty())
		{
			return null;
		}
		SyncPayload p = new SyncPayload();
		p.player = player;
		if (!drops.isEmpty())
		{
			p.drops = new ArrayList<>();
			while (!drops.isEmpty() && p.drops.size() < DROPS_PER_REQUEST)
			{
				p.drops.add(drops.removeFirst());
			}
		}
		if (!patches.isEmpty())
		{
			List<SyncPayload.Patch> list = new ArrayList<>();
			Iterator<SyncPayload.Patch> it = patches.values().iterator();
			while (it.hasNext() && list.size() < PATCHES_PER_REQUEST)
			{
				list.add(it.next());
				it.remove();
			}
			p.farming = new SyncPayload.Farming(now, list);
		}
		p.bank = bank;
		p.slayer = slayer;
		p.quests = quests;
		p.skills = skills;
		bank = null;
		slayer = null;
		quests = null;
		skills = null;
		return p;
	}

	/**
	 * Puts back a payload whose send failed, so it is retried. Anything newer that arrived
	 * meanwhile wins: an older snapshot never replaces a newer one.
	 */
	synchronized void restore(SyncPayload p)
	{
		if (p.drops != null)
		{
			for (int i = p.drops.size() - 1; i >= 0; i--)
			{
				drops.addFirst(p.drops.get(i));
			}
			while (drops.size() > MAX_DROPS)
			{
				drops.removeFirst();
			}
		}
		if (p.farming != null)
		{
			for (SyncPayload.Patch patch : p.farming.patches)
			{
				SyncPayload.Patch newer = patches.get(patch.key);
				if (newer == null || newer.observedAt < patch.observedAt)
				{
					patches.put(patch.key, patch);
				}
			}
		}
		if (bank == null)
		{
			bank = p.bank;
		}
		if (slayer == null)
		{
			slayer = p.slayer;
		}
		if (quests == null)
		{
			quests = p.quests;
		}
		if (skills == null)
		{
			skills = p.skills;
		}
	}

	synchronized int dropCount()
	{
		return drops.size();
	}
}
