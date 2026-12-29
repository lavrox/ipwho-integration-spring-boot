package com.lavrox.ipwho;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/** Applies {@link BlockCountries} and {@link AllowCountries} to the handler Spring MVC chose. */
final class IpwhoAnnotationInterceptor implements HandlerInterceptor {

	private final Map<Key, List<Rule>> known = new ConcurrentHashMap<>();

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
			throws Exception {
		for (Rule rule : rulesFor(handler)) {
			if (!rule.enforce(request, response)) {
				return false;
			}
		}
		return true;
	}

	List<Rule> rulesFor(Object handler) {
		Class<?> type = (handler instanceof HandlerMethod method) ? method.getBeanType() : handler.getClass();
		Method method = (handler instanceof HandlerMethod handlerMethod) ? handlerMethod.getMethod() : null;
		return this.known.computeIfAbsent(new Key(type, method), IpwhoAnnotationInterceptor::read);
	}

	private static List<Rule> read(Key key) {
		List<Rule> rules = new ArrayList<>();
		add(rules, key.type(), key.type().getName());
		if (key.method() != null) {
			add(rules, key.method(), key.type().getName() + "." + key.method().getName());
		}
		return List.copyOf(rules);
	}

	private static void add(List<Rule> rules, AnnotatedElement element, String where) {
		BlockCountries block = find(element, BlockCountries.class);
		if (block != null) {
			rules.add(Rule.block(Arrays.asList(block.value()), "@BlockCountries on " + where)
				.with(block.blockUnknown(), block.status()));
		}
		AllowCountries allow = find(element, AllowCountries.class);
		if (allow != null) {
			rules.add(Rule.allow(Arrays.asList(allow.value()), "@AllowCountries on " + where)
				.with(allow.blockUnknown(), allow.status()));
		}
	}

	// Also finds annotations on superclasses, interfaces and overridden methods.
	private static <A extends Annotation> A find(AnnotatedElement element, Class<A> annotation) {
		return AnnotatedElementUtils.findMergedAnnotation(element, annotation);
	}

	private record Key(Class<?> type, Method method) {
	}

}
