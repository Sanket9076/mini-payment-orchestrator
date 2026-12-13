package com.orchestrator.processor;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "orchestrator.processors")
public class ProcessorProperties {

    private Map<String, ProcessorConfig> configs = new LinkedHashMap<>();

    public Map<String, ProcessorConfig> getConfigs() {
        return configs;
    }

    public void setConfigs(Map<String, ProcessorConfig> configs) {
        this.configs = configs;
    }
}
