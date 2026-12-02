package com.weave.common.config;
import com.weave.common.facade.CommonFacade;
import com.weave.global.auth.CurrentMemberProvider;
import com.weave.global.exception.*;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;

/** Additional VIEWER restriction only. It does not replace existing action/role checks. */
@Configuration
public class ProjectReadOnlyWebConfig implements WebMvcConfigurer {
    private final ObjectProvider<CurrentMemberProvider> members;
    private final ObjectProvider<CommonFacade> common;
    public ProjectReadOnlyWebConfig(ObjectProvider<CurrentMemberProvider> members, ObjectProvider<CommonFacade> common) {
        this.members=members;this.common=common;
    }
    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler) {
                if (!(handler instanceof HandlerMethod) || Set.of("GET","HEAD","OPTIONS").contains(request.getMethod())) return true;
                Object raw=request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
                if (!(raw instanceof Map<?,?> variables) || !(variables.get("projectId") instanceof String id)) return true;
                UUID projectId;
                try { projectId=UUID.fromString(id); }
                catch (IllegalArgumentException exception) { throw new BusinessException(GlobalErrorCode.INVALID_INPUT); }
                var actor=members.getObject().resolve(request).orElseThrow(()->new BusinessException(GlobalErrorCode.UNAUTHORIZED));
                common.getObject().assertProjectNotReadOnly(actor.companyMemberId(),projectId);
                return true;
            }
        }).addPathPatterns("/api/v1/projects/**").order(-100);
    }
}
