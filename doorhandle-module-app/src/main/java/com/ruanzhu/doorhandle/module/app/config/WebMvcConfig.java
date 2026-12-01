package com.ruanzhu.doorhandle.module.app.config;

import com.ruanzhu.doorhandle.module.infra.security.OperationAuditInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC configuration for frontend assets only.
 * Upload directories are served through controllers with path validation.
 */
@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final OperationAuditInterceptor operationAuditInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Both preview endpoints read models and return the result within the request.
        registry.addInterceptor(operationAuditInterceptor).addPathPatterns("/api/**")
                .excludePathPatterns("/api/image-detection/preview", "/api/image-detection/upload");
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/")
                .addResourceLocations("file:./frontend/dist/");
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/{spring:\\w+}")
                .setViewName("forward:/");
        registry.addViewController("/**/{spring:\\w+}")
                .setViewName("forward:/");
        registry.addViewController("/{spring:\\w+}/**{spring:?!(\\.js|\\.css|\\.png|\\.jpg|\\.jpeg|\\.gif|\\.svg)$}")
                .setViewName("forward:/");
    }
}
