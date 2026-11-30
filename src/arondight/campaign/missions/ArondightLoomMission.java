package arondight.campaign.missions;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.FactionAPI.ShipPickMode;
import com.fs.starfarer.api.campaign.FleetAssignment;
import com.fs.starfarer.api.campaign.InteractionDialogAPI;
import com.fs.starfarer.api.campaign.LocationAPI;
import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.campaign.StarSystemAPI;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.campaign.rules.MemoryAPI;
import com.fs.starfarer.api.impl.campaign.fleets.FleetFactoryV3;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.impl.campaign.ids.FleetTypes;
import com.fs.starfarer.api.impl.campaign.ids.MemFlags;
import com.fs.starfarer.api.impl.campaign.ids.Tags;
import com.fs.starfarer.api.impl.campaign.missions.hub.HubMission;
import com.fs.starfarer.api.impl.campaign.missions.hub.HubMissionWithSearch;
import com.fs.starfarer.api.impl.campaign.missions.hub.MissionFleetAutoDespawn;
import com.fs.starfarer.api.impl.campaign.missions.hub.MissionTrigger.TriggerAction;
import com.fs.starfarer.api.impl.campaign.missions.hub.MissionTrigger.TriggerActionContext;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.api.util.WeightedRandomPicker;
import org.lwjgl.util.vector.Vector2f;

import arondight.campaign.ArondightQuest;
import arondight.balance.LoomSite;
import arondight.balance.WatchBudget;
import arondight.campaign.ArondightSoloBattle;
import arondight.campaign.ArondightSurvival;

public class ArondightLoomMission extends HubMissionWithSearch {

	public static enum Stage {
		GO_TO_SYSTEM,
		DEFEAT_WARDENS,
		THE_LOOM,
		COMPLETED,
	}

	public static final String WARDENS_DEFEAT_TRIGGER = "ArondightWardensDefeated";
	public static final String WARDEN_FLEET_FLAG = "$arondight_wardenFleet";
	public static final String GLOBAL_REF = "$arondight_loom_ref";
	public static final String WARDEN_IMPORTANT_FLAG = "$arondight_warden_imp";
	public static final String WATCH_NAME = "Quarantine Watch";
	public static final String HABITAT_ENTITY = "arondight_habitat";
	public static final String HABITAT_FLAG = "$arondight_habitat";
	public static final String HABITAT_IMPORTANT_FLAG = "$arondight_loom_imp";

	protected StarSystemAPI system;
	protected SectorEntityToken habitat;

	@Override
	protected boolean create(MarketAPI createdAt, boolean barEvent) {
		clearStaleReference(this);
		if (!setGlobalReference(GLOBAL_REF)) {
			return false;
		}

		system = pickSite(createdAt);
		if (system == null) return false;

		habitat = spawnEntity(HABITAT_ENTITY, new LocData(EntityLocationType.HIDDEN, null, system, false));
		if (habitat == null) return false;
		dressHabitat();

		setStartingStage(Stage.GO_TO_SYSTEM);
		addSuccessStages(Stage.COMPLETED);

		connectWithGlobalFlag(Stage.GO_TO_SYSTEM, Stage.DEFEAT_WARDENS, ArondightQuest.AT_LOOM_SYSTEM);
		connectWithGlobalFlag(Stage.DEFEAT_WARDENS, Stage.THE_LOOM, ArondightQuest.WARDENS_DEFEATED);
		connectWithGlobalFlag(Stage.THE_LOOM, Stage.COMPLETED, ArondightQuest.M1_DONE);

		beginEnteredLocationTrigger(system, Stage.GO_TO_SYSTEM);
		triggerSetGlobalMemoryValue(ArondightQuest.AT_LOOM_SYSTEM, true);
		triggerCustomAction(new SpawnWatchAction(habitat));
		endTrigger();

		changes.add(new SoloRestoreOnAbort());

		return true;
	}

	public static boolean canBeGivenAt(MarketAPI market) {
		return !sitePool(market).isEmpty();
	}

	static void clearStaleReference(ArondightLoomMission creating) {
		if (ArondightQuest.mem(ArondightQuest.QUEST_ACCEPTED)) return;
		MemoryAPI memory = Global.getSector().getMemoryWithoutUpdate();
		if (!memory.contains(GLOBAL_REF)) return;
		Object held = memory.get(GLOBAL_REF);
		memory.unset(GLOBAL_REF);
		if (held instanceof ArondightLoomMission && held != creating) {
			((ArondightLoomMission) held).retireStale();
		}
	}

	protected void retireStale() {
		if (currentStage != null && !isEnded()) {
			endImmediately();
		}
		abort();
		if (!ArondightQuest.gone(habitat) && habitat.getContainingLocation() != null) {
			habitat.getContainingLocation().removeEntity(habitat);
		}
	}

	public static List<StarSystemAPI> sitePool(MarketAPI createdAt) {
		List<StarSystemAPI> all = Global.getSector().getStarSystems();
		int n = all.size();
		Vector2f from = createdAt == null ? null : createdAt.getLocationInHyperspace();
		StarSystemUnexploredReq fresh = new StarSystemUnexploredReq();
		boolean[] eligible = new boolean[n];
		float[] distLY = new float[n];
		boolean[] unexplored = new boolean[n];
		for (int i = 0; i < n; i++) {
			StarSystemAPI candidate = all.get(i);
			eligible[i] = isThemedSite(candidate);
			distLY[i] = from == null ? 0f : Misc.getDistanceLY(from, candidate.getLocation());
			unexplored[i] = fresh.systemMatchesRequirement(candidate);
		}
		int[] picks = LoomSite.pool(eligible, distLY, unexplored);
		if (picks.length == 0) {
			for (int i = 0; i < n; i++) {
				eligible[i] = isFallbackSite(all.get(i));
			}
			picks = LoomSite.pool(eligible, distLY, unexplored);
		}
		List<StarSystemAPI> pool = new ArrayList<StarSystemAPI>(picks.length);
		for (int i : picks) {
			pool.add(all.get(i));
		}
		return pool;
	}

	static boolean isRuledOut(StarSystemAPI candidate) {
		return candidate.hasTag(Tags.THEME_UNSAFE) || candidate.hasTag(Tags.THEME_CORE_POPULATED)
				|| candidate.hasTag(Tags.THEME_HIDDEN);
	}

	static boolean isThemedSite(StarSystemAPI candidate) {
		if (isRuledOut(candidate)) return false;
		return candidate.hasTag(Tags.THEME_DERELICT) || candidate.hasTag(Tags.THEME_MISC)
				|| candidate.hasTag(Tags.THEME_RUINS);
	}

	static boolean isFallbackSite(StarSystemAPI candidate) {
		if (isRuledOut(candidate)) return false;
		if (candidate.hasTag(Tags.SYSTEM_CUT_OFF_FROM_HYPER) || candidate.hasTag(Tags.SYSTEM_ABYSSAL)
				|| candidate.isDeepSpace()) {
			return false;
		}
		if (candidate.getJumpPoints().isEmpty()) return false;
		return Misc.getMarketsInLocation(candidate).isEmpty();
	}

	protected StarSystemAPI pickSite(MarketAPI createdAt) {
		WeightedRandomPicker<StarSystemAPI> picker = new WeightedRandomPicker<StarSystemAPI>(genRandom);
		picker.addAll(sitePool(createdAt));
		return picker.pick();
	}

	@Override
	protected void endSuccess(InteractionDialogAPI dialog, Map<String, MemoryAPI> memoryMap) {
		super.endSuccess(dialog, memoryMap);
		ArondightQuest.set(ArondightQuest.WARDENS_DEFEATED);
		ArondightQuest.set(ArondightQuest.M1_DONE);
	}

	public static class SoloRestoreOnAbort implements Abortable {
		@Override
		public void abort(HubMission mission, boolean missionOver) {
			ArondightSoloBattle.restoreIfLeftOver();
		}
	}

	protected void dressHabitat() {
		habitat.getMemoryWithoutUpdate().set(HABITAT_FLAG, true);
		habitat.setDiscoverable(true);
		makeImportant(habitat, HABITAT_IMPORTANT_FLAG,
				Stage.GO_TO_SYSTEM, Stage.DEFEAT_WARDENS, Stage.THE_LOOM);
	}

	protected void ensureGenRandom() {
		if (genRandom == null) {
			setGenRandom(new Random());
		}
	}

	protected void ensureHabitat() {
		if (system == null || !ArondightQuest.gone(habitat)) return;
		SectorEntityToken fresh = spawnEntity(HABITAT_ENTITY,
				new LocData(EntityLocationType.HIDDEN, null, system, false));
		if (fresh == null) return;
		habitat = fresh;
		dressHabitat();
	}

	public static void holdWatchAt(CampaignFleetAPI fleet, SectorEntityToken station, HubMission mission) {
		if (fleet == null || station == null) return;
		fleet.clearAssignments();
		fleet.addAssignment(FleetAssignment.ORBIT_AGGRESSIVE, station, 3650f);
		if (mission != null && !fleet.hasScriptOfClass(MissionFleetAutoDespawn.class)) {
			fleet.addScript(new MissionFleetAutoDespawn(mission, fleet));
		}
	}

	public static void hardenWatch(CampaignFleetAPI fleet) {
		if (fleet == null) return;
		fleet.getMemoryWithoutUpdate().set(MemFlags.FLEET_IGNORES_OTHER_FLEETS, true);
		fleet.getMemoryWithoutUpdate().set(MemFlags.FLEET_IGNORED_BY_OTHER_FLEETS, true);
		NoEvadeStrategicModule.install(fleet);
	}

	public static CampaignFleetAPI buildWatchFleet(TriggerActionContext context, Vector2f locInHyper,
			boolean survival) {
		CreateFleetAction create = new CreateFleetAction(FleetTypes.PATROL_MEDIUM,
				locInHyper, FleetSize.MEDIUM, FleetQuality.HIGHER, Factions.DERELICT);
		create.nameOverride = WATCH_NAME;
		if (survival) {
			create.combatFleetPointsOverride = survivalWatchPoints(context);
		}
		create.doAction(context);
		return context.fleet;
	}

	static float survivalWatchPoints(TriggerActionContext context) {
		Random random = context.mission instanceof ArondightLoomMission
				? ((ArondightLoomMission) context.mission).genRandom : null;
		if (random == null) random = Misc.random;
		FactionAPI faction = Global.getSector().getFaction(Factions.DERELICT);
		float maxPoints = faction.getApproximateMaxFPPerFleet(ShipPickMode.PRIORITY_THEN_ALL);
		float doctrineMult = FleetFactoryV3.getDoctrineNumShipsMult(
				faction.getDoctrine().getNumShips());
		return WatchBudget.survivalPoints(random.nextFloat(), doctrineMult, maxPoints,
				ArondightSurvival.watchFpMult());
	}

	public static class SpawnWatchAction implements TriggerAction {
		protected SectorEntityToken habitat;

		public SpawnWatchAction(SectorEntityToken habitat) {
			this.habitat = habitat;
		}

		@Override
		public void doAction(TriggerActionContext context) {
			if (ArondightQuest.gone(habitat)) return;
			if (!(context.mission instanceof ArondightLoomMission)) return;
			ArondightLoomMission mission = (ArondightLoomMission) context.mission;
			mission.ensureGenRandom();

			CampaignFleetAPI fleet = buildWatchFleet(context, habitat.getLocationInHyperspace(),
					ArondightSurvival.isSurvivalCampaign());
			if (fleet == null) return;

			String reason = mission.getReason();
			new SetFleetFlagsWithReasonAction(reason, false,
					MemFlags.MEMORY_KEY_MAKE_HOSTILE,
					MemFlags.MEMORY_KEY_MAKE_AGGRESSIVE).doAction(context);
			new SetFleetFlagAction(MemFlags.MEMORY_KEY_MAKE_AGGRESSIVE_ONE_BATTLE_ONLY,
					false, (Object[]) null).doAction(context);
			new SetFleetFlagsWithReasonAction(reason, false,
					MemFlags.MEMORY_KEY_LOW_REP_IMPACT).doAction(context);

			habitat.getContainingLocation().addEntity(fleet);
			Vector2f at = Misc.getPointAtRadius(habitat.getLocation(), 200f);
			fleet.setLocation(at.x, at.y);
			new SetFleetFlagAction(WARDEN_FLEET_FLAG, false, (Object[]) null).doAction(context);

			holdWatchAt(fleet, habitat, mission);
			hardenWatch(fleet);
			new FleetMakeImportantAction(WARDEN_IMPORTANT_FLAG, Stage.DEFEAT_WARDENS)
					.doAction(context);
			new AddFleetDefeatTriggerAction(WARDENS_DEFEAT_TRIGGER, false).doAction(context);
		}
	}

	public void ensureWatch() {
		if (isEnded()) return;
		ensureGenRandom();
		ensureHabitat();
		if (ArondightQuest.gone(habitat)) return;
		LocationAPI where = habitat.getContainingLocation();
		if (where == null) return;
		if (ArondightQuest.hasLiveFleet(where, WARDEN_FLEET_FLAG)
				|| currentStage != Stage.DEFEAT_WARDENS) {
			return;
		}
		if (ArondightQuest.mem(ArondightQuest.WARDENS_DEFEATED)
				|| ArondightQuest.mem(ArondightQuest.M1_DONE)) {
			return;
		}
		new SpawnWatchAction(habitat).doAction(new TriggerActionContext(this));
	}

	@Override
	protected void updateInteractionDataImpl() {
		set("$arondight_loom_systemName", system.getNameWithLowercaseTypeShort());
		set("$arondight_loom_dist", getDistanceLY(habitat));
	}

	@Override
	public void addDescriptionForNonEndStage(TooltipMakerAPI info, float width, float height) {
		float opad = 10f;
		if (currentStage == Stage.GO_TO_SYSTEM) {
			info.addPara(arondight.ArondightStrings.quest("quest_loom_desc_go",
					system.getNameWithLowercaseTypeShort()), opad);
		} else if (currentStage == Stage.DEFEAT_WARDENS) {
			info.addPara(arondight.ArondightStrings.quest("quest_loom_desc_wardens"), opad);
		} else if (currentStage == Stage.THE_LOOM) {
			info.addPara(arondight.ArondightStrings.quest("quest_loom_desc_dock"), opad);
		}
	}

	@Override
	public boolean addNextStepText(TooltipMakerAPI info, Color tc, float pad) {
		if (currentStage == Stage.GO_TO_SYSTEM) {
			info.addPara(getGoToSystemTextShort(system), tc, pad);
			return true;
		} else if (currentStage == Stage.DEFEAT_WARDENS) {
			info.addPara(arondight.ArondightStrings.quest("quest_loom_step_wardens"), tc, pad);
			return true;
		} else if (currentStage == Stage.THE_LOOM) {
			info.addPara(arondight.ArondightStrings.quest("quest_loom_step_dock"), tc, pad);
			return true;
		}
		return false;
	}

	@Override
	public String getBaseName() {
		return "The Loom";
	}
}
