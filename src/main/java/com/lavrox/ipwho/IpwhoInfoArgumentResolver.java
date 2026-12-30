package com.lavrox.ipwho;

import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** Lets a controller method take an {@link IpwhoInfo} or {@code Optional<IpwhoInfo>} parameter. */
final class IpwhoInfoArgumentResolver implements HandlerMethodArgumentResolver {

	@Override
	public boolean supportsParameter(MethodParameter parameter) {
		return parameter.nestedIfOptional().getNestedParameterType() == IpwhoInfo.class;
	}

	@Override
	public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
			NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
		HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
		Optional<IpwhoInfo> found = IpwhoInfo.from(request);
		if (parameter.getParameterType() == Optional.class) {
			return found;
		}
		return found
			.orElseThrow(() -> new IllegalStateException("ipwho: the ipwho filter did not run for this request"));
	}

}
