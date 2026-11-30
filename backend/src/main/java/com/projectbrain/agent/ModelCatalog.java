package com.projectbrain.agent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;

import com.projectbrain.agent.api.ModelInfo;
import com.projectbrain.agent.api.ModelPricing;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(ModelProperties.class)
class ModelCatalog implements ModelPricing {

	private final List<ModelInfo> models;

	ModelCatalog(ModelProperties properties) {
		this.models = properties.models();
	}

	@Override
	public Optional<ModelInfo> find(String provider, String model) {
		return models.stream()
			.filter(info -> info.provider().equals(provider) && info.model().equals(model))
			.findFirst();
	}

	@Override
	public BigDecimal cost(String provider, String model, long inputTokens, long outputTokens) {
		return find(provider, model)
			.map(info -> info.inputUsdPerMillion().multiply(BigDecimal.valueOf(inputTokens))
				.add(info.outputUsdPerMillion().multiply(BigDecimal.valueOf(outputTokens)))
				.movePointLeft(6))
			.orElse(BigDecimal.ZERO)
			.setScale(6, RoundingMode.HALF_UP);
	}

	@Override
	public List<ModelInfo> all() {
		return models;
	}

}
