package com.velan.production.notification;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

class ApplicationYamlDuplicateKeyTest {

    @Test
    void applicationYamlLoadsWithoutDuplicateKeys() throws Exception {
        ClassPathResource resource = new ClassPathResource("application.yml");
        assertThat(new YamlPropertySourceLoader().load("application", resource)).isNotEmpty();

        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        Yaml yaml = new Yaml(options);
        try (InputStream in = resource.getInputStream()) {
            Object parsed = yaml.load(in);
            assertThat(parsed).isNotNull();
        }
    }
}
