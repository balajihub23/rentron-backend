package com.jcbbooking.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final UploadFolder uploads;

    public WebConfig(UploadFolder uploads) { this.uploads = uploads; }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String baseDirStr = uploads.root().toString();
        java.io.File baseFolder = new java.io.File(baseDirStr);
        String location = baseFolder.toURI().toString();
        if (!location.endsWith("/")) {
            location += "/";
        }
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(location);
    }
}
