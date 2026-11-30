package com.projectbrain.delivery;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({ GitHubProperties.class, WorkerProperties.class })
class GitHubConfiguration {

}
