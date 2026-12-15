package gg.rsdb.sync;

import com.google.gson.Gson;
import com.google.inject.Provides;
import gg.rsdb.sync.farming.FarmingReader;
import gg.rsdb.sync.hunter.BirdHouseReader;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.regex.Pattern;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.WidgetNode;
import net.runelite.api.WorldType;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.widgets.WidgetModalMode;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.NpcLootReceived;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.http.api.loottracker.LootRecordType;
import okhttp3.OkHttpClient;

/**
 * Sends drops, bank, farming and bird house timers, slayer task, quests and skill XP to
 * rsdb.gg for the RSDB app, only while a link code is set. Event handlers run on the client
 * thread and only read game state into the pending batch; JSON and HTTP happen on the
 * executor and OkHttp threads.
 */
@Slf4j
@PluginDescriptor(
	name = "RSDB Sync",
	description = "Sends your drops, bank, farming timers, slayer task, quests and XP to rsdb.gg for the RSDB app (needs a link code)",
	tags = {"rsdb", "sync", "companion", "app", "farming", "bank", "loot", "slayer"}
)
public class RsdbSyncPlugin extends Plugin
{
	/** Ticks to wait after login before reading quests and skills (varps arrive just after login). */
	private static final int LOGIN_READ_DELAY_TICKS = 5;
	private static final Pattern PLAYER_NAME = Pattern.compile("^[A-Za-z0-9 _-]{1,12}$");
	/** Skills rsdb.gg accepts; anything new is left out rather than failing the batch. */
	private static final Set<String> SKILLS = Set.of(
		"attack", "defence", "strength", "hitpoints", "ranged", "prayer", "magic", "cooking", "woodcutting",
		"fletching", "fishing", "firemaking", "crafting", "smithing", "mining", "herblore", "agility", "thieving",
		"slayer", "farming", "runecraft", "hunter", "construction", "sailing");

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private RsdbSyncConfig config;

	@Inject
	private ConfigManager configManager;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ChatMessageManager chatMessageManager;

	@Inject
	private OkHttpClient okHttpClient;

	@Inject
	private Gson gson;

	@Inject
	private ScheduledExecutorService executor;

	private final PendingBatch batch = new PendingBatch();
	private SyncClient sync;
	private FarmingReader farming;
	private BirdHouseReader birdHouses;
	private SlayerReader slayer;

	private volatile String code;
	/** Tick of this login, or -1 when logged out. Region loads also fire LOGGED_IN, so it is set once. */
	private int loginTick = -1;
	private boolean loginReadDone;
	private boolean slayerDirty;
	private SyncPayload.Slayer lastSlayer;
	private SyncPayload.Bank lastBank;
	private int lastModalCloseTick;

	@Provides
	RsdbSyncConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(RsdbSyncConfig.class);
	}

	@Override
	protected void startUp()
	{
		code = LinkCode.normalize(config.linkCode());
		ProfileStore store = new ProfileStore()
		{
			@Override
			public String get(String key)
			{
				return configManager.getRSProfileConfiguration(RsdbSyncConfig.GROUP, key);
			}

			@Override
			public void set(String key, String value)
			{
				configManager.setRSProfileConfiguration(RsdbSyncConfig.GROUP, key, value);
			}
		};
		farming = new FarmingReader(client, store);
		birdHouses = new BirdHouseReader(client, store);
		slayer = new SlayerReader(client);
		sync = new SyncClient(batch, new OkHttpTransport(okHttpClient), gson, executor, new Backoff(new Random()),
			System::currentTimeMillis, () -> code, this::badCode);
		sync.start();
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			loginTick = client.getTickCount();
			slayerDirty = true;
		}
	}

	@Override
	protected void shutDown()
	{
		sync.stop();
		batch.clear();
		lastSlayer = null;
		lastBank = null;
	}

	/** Sending is on only with a code, on a normal world (not Leagues, Deadman or beta worlds). */
	private boolean active()
	{
		return code != null && client.getGameState() == GameState.LOGGED_IN
			&& RuneScapeProfileType.getCurrent(client) == RuneScapeProfileType.STANDARD
			&& !sync.isCodeRejected();
	}

	private void badCode(String rejected)
	{
		chatMessageManager.queue(QueuedMessage.builder()
			.type(ChatMessageType.CONSOLE)
			.runeLiteFormattedMessage("RSDB Sync: rsdb.gg does not recognise this link code (it may have been revoked). Paste a new code from the RSDB app to sync again.")
			.build());
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged e)
	{
		if (RsdbSyncConfig.GROUP.equals(e.getGroup()))
		{
			// Config changes arrive on the Swing thread; the readers belong to the client thread.
			clientThread.invokeLater(() -> applyConfigChange(e.getKey()));
		}
	}

	private void applyConfigChange(String key)
	{
		if (RsdbSyncConfig.LINK_CODE.equals(key))
		{
			String next = LinkCode.normalize(config.linkCode());
			if (!Objects.equals(next, code))
			{
				batch.clear();
				code = next;
				sync.codeChanged();
				lastSlayer = null;
				lastBank = null;
				// Send a fresh login snapshot to the new code on the next ticks.
				loginTick = client.getGameState() == GameState.LOGGED_IN ? client.getTickCount() : -1;
				loginReadDone = false;
				slayerDirty = true;
				farming.reset();
				birdHouses.reset();
			}
			return;
		}
		if (!config.syncDrops())
		{
			batch.clearDrops();
		}
		if (!config.syncBank())
		{
			batch.clearBank();
			lastBank = null;
		}
		if (!config.syncFarming())
		{
			batch.clearFarming();
		}
		if (!config.syncSlayer())
		{
			batch.clearSlayer();
			lastSlayer = null;
		}
		if (!config.syncQuests())
		{
			batch.clearQuests();
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		GameState s = e.getGameState();
		if (s == GameState.LOGGING_IN || s == GameState.LOGIN_SCREEN)
		{
			// Possibly another account next: nothing seen so far carries over.
			farming.reset();
			birdHouses.reset();
			lastSlayer = null;
			lastBank = null;
			loginTick = -1;
			loginReadDone = false;
		}
		else if (s == GameState.LOGGED_IN && loginTick < 0)
		{
			loginTick = client.getTickCount();
			slayerDirty = true;
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed e)
	{
		if (e.getModalMode() != WidgetModalMode.NON_MODAL)
		{
			lastModalCloseTick = client.getTickCount();
		}
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged e)
	{
		if (SlayerReader.isSlayerVar(e.getVarpId(), e.getVarbitId()))
		{
			slayerDirty = true;
		}
	}

	@Subscribe
	public void onGameTick(GameTick t)
	{
		if (!active())
		{
			return;
		}
		long now = System.currentTimeMillis();
		Player local = client.getLocalPlayer();
		if (local == null)
		{
			return;
		}
		String name = Loot.clean(local.getName(), 12);
		batch.setPlayer(name != null && PLAYER_NAME.matcher(name).matches() ? name : null);

		if (loginTick < 0)
		{
			return;
		}
		if (!loginReadDone && client.getTickCount() - loginTick >= LOGIN_READ_DELAY_TICKS)
		{
			loginReadDone = true;
			if (config.syncQuests())
			{
				readQuestsAndSkills(now);
			}
		}

		if (slayerDirty && config.syncSlayer() && client.getTickCount() > loginTick)
		{
			SyncPayload.Slayer s = slayer.read(now);
			if (s != null)
			{
				slayerDirty = false;
				if (!s.equals(lastSlayer))
				{
					lastSlayer = s;
					batch.setSlayer(s);
				}
			}
		}

		if (config.syncFarming())
		{
			WorldPoint loc = WorldPoint.fromLocalInstance(client, local.getLocalLocation());
			long unixNow = Instant.now().getEpochSecond();
			if (!modalOpen())
			{
				List<SyncPayload.Patch> patches = farming.update(loc, client.getTickCount() - lastModalCloseTick, isLeagues(), unixNow);
				if (!patches.isEmpty())
				{
					batch.addPatches(patches);
				}
			}
			// Bird house varps are only sent after the welcome screen is closed.
			if (client.getWidget(InterfaceID.WelcomeScreen.MOTW) == null)
			{
				List<SyncPayload.Patch> houses = birdHouses.update(loc, unixNow);
				if (!houses.isEmpty())
				{
					batch.addPatches(houses);
				}
			}
		}
	}

	private boolean modalOpen()
	{
		for (WidgetNode node : client.getComponentTable())
		{
			if (node.getModalMode() != WidgetModalMode.NON_MODAL)
			{
				return true;
			}
		}
		return false;
	}

	private boolean isLeagues()
	{
		Set<WorldType> types = client.getWorldType();
		return types.contains(WorldType.SEASONAL) && !types.contains(WorldType.DEADMAN);
	}

	private void readQuestsAndSkills(long now)
	{
		List<SyncPayload.QuestState> quests = new ArrayList<>();
		for (Quest quest : Quest.values())
		{
			QuestState state = quest.getState(client);
			String s = state == QuestState.FINISHED ? "finished" : state == QuestState.IN_PROGRESS ? "in_progress" : "not_started";
			String questName = Loot.clean(quest.getName(), 80);
			if (questName != null && quests.size() < 400)
			{
				quests.add(new SyncPayload.QuestState(questName, s));
			}
		}
		batch.setQuests(new SyncPayload.Quests(now, quests));

		SyncPayload.Skills skills = new SyncPayload.Skills(now, new LinkedHashMap<>());
		for (Skill skill : Skill.values())
		{
			String key = skill.getName().toLowerCase(Locale.ROOT);
			if (SKILLS.contains(key))
			{
				skills.xp.put(key, client.getSkillExperience(skill));
			}
		}
		batch.setSkills(skills);
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged e)
	{
		if (e.getContainerId() != InventoryID.BANK || !active() || !config.syncBank())
		{
			return;
		}
		ItemContainer bank = e.getItemContainer();
		if (bank == null)
		{
			return;
		}
		List<SyncPayload.Item> items = new ArrayList<>();
		for (Item item : bank.getItems())
		{
			int id = item.getId();
			if (id <= 0 || item.getQuantity() <= 0 || itemManager.getItemComposition(id).getPlaceholderTemplateId() != -1)
			{
				continue;
			}
			items.add(new SyncPayload.Item(id, item.getQuantity()));
			if (items.size() == 1600)
			{
				break;
			}
		}
		SyncPayload.Bank b = new SyncPayload.Bank(System.currentTimeMillis(), items);
		// The sender coalesces changes made within its interval, so a burst of deposits is one request.
		if (!b.equals(lastBank))
		{
			lastBank = b;
			batch.setBank(b);
		}
	}

	@Subscribe
	public void onNpcLootReceived(NpcLootReceived e)
	{
		if (!active() || !config.syncDrops())
		{
			return;
		}
		NPC npc = e.getNpc();
		SyncPayload.Drop drop = Loot.drop(npc.getName(), "npc", npc.getCombatLevel(), e.getItems(), System.currentTimeMillis());
		if (drop != null)
		{
			batch.addDrop(drop);
		}
	}

	/** Loot from chests, minigames and pickpocketing (posted by the Loot Tracker plugin). NPC kills come from NpcLootReceived. */
	@Subscribe
	public void onLootReceived(LootReceived e)
	{
		if (!active() || !config.syncDrops() || e.getType() == LootRecordType.NPC)
		{
			return;
		}
		SyncPayload.Drop drop = Loot.drop(e.getName(), Loot.sourceType(e.getType()), e.getCombatLevel(), e.getItems(), System.currentTimeMillis());
		if (drop != null)
		{
			batch.addDrop(drop);
		}
	}
}
