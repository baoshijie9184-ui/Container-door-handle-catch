package com.ruanzhu.doorhandle.server.config;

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
        // Single-image preview returns the Worker result without creating a task.
        registry.addInterceptor(operationAuditInterceptor).addPathPatterns("/api/**")
                .excludePathPatterns("/api/image-detection/preview");
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/")
                .addResourceLocations("file:./frontend/dist/");
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        // Unknown API paths must reach the resource 404 handler, including non-GET requests.
        String page = "/{section:(?!api$)\\w+}";
        registry.addViewController(page)
                .setViewName("forward:/");
        registry.addViewController("/{section:(?!api$).+}/**/{spring:\\w+}")
                .setViewName("forward:/");
        registry.addViewController(page + "/**{spring:?!(\\.js|\\.css|\\.png|\\.jpg|\\.jpeg|\\.gif|\\.svg)$}")
                .setViewName("forward:/");
    }
}
