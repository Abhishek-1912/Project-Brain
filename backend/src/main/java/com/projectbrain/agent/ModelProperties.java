package com.projectbrain.agent;

import java.util.List;

import com.projectbrain.agent.api.ModelInfo;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("projectbrain.ai")
record ModelProperties(List<ModelInfo> models) {

	ModelProperties {
		models = models == null ? List.of() : List.copyOf(models);
	}

}
