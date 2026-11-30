package arondight.campaign.missions;

import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.campaign.ai.ModularFleetAIAPI;
import com.fs.starfarer.api.campaign.ai.StrategicModulePlugin;
import com.fs.starfarer.api.util.TimeoutTracker;

public class NoEvadeStrategicModule implements StrategicModulePlugin {

	protected StrategicModulePlugin inner;

	public NoEvadeStrategicModule(StrategicModulePlugin inner) {
		this.inner = inner;
	}

	public static void install(CampaignFleetAPI fleet) {
		if (fleet == null || !(fleet.getAI() instanceof ModularFleetAIAPI)) return;
		ModularFleetAIAPI ai = (ModularFleetAIAPI) fleet.getAI();
		StrategicModulePlugin current = ai.getStrategicModule();
		if (current == null || current instanceof NoEvadeStrategicModule) return;
		ai.setStrategicModule(new NoEvadeStrategicModule(current));
	}

	@Override
	public boolean isAllowedToEvade(SectorEntityToken other) {
		return false;
	}

	@Override
	public void advance(float days) {
		inner.advance(days);
	}

	@Override
	public boolean isAllowedToEngage(SectorEntityToken other) {
		return inner.isAllowedToEngage(other);
	}

	@Override
	public void dumpExcessCargoIfNeeded() {
		inner.dumpExcessCargoIfNeeded();
	}

	@Override
	public TimeoutTracker<SectorEntityToken> getDoNotAttack() {
		return inner.getDoNotAttack();
	}
}
