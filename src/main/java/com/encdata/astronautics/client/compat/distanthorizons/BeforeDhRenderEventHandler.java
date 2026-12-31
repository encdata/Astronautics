package com.encdata.astronautics.client.compat.distanthorizons;

import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiCancelableEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;

public class BeforeDhRenderEventHandler extends DhApiBeforeRenderEvent
{	
	@Override 
	public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event)
	{
		DistantHorizonsCompat.disableDH();
	}
}