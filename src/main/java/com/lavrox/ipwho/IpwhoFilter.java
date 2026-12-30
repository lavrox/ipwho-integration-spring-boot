package com.lavrox.ipwho;

import java.io.IOException;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Looks up each request's visitor, then applies the application-wide country rules.
 * The starter registers it.
 */
public final class IpwhoFilter extends OncePerRequestFilter {

	/**
	 * After Spring's forwarded-header filter and before Spring Security's filters, so the
	 * application-wide rules also cover what Spring Security answers itself.
	 */
	public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 100;

	private final IpwhoClient client;

	private final IpwhoClientIpResolver clientIp;

	private final IpwhoSkip skip;

	private final IpwhoRefusalHandler refusalHandler;

	private final List<Rule> rules;

	IpwhoFilter(IpwhoClient client, IpwhoClientIpResolver clientIp, IpwhoSkip skip,
			IpwhoRefusalHandler refusalHandler, List<Rule> rules) {
		this.client = client;
		this.clientIp = clientIp;
		this.skip = skip;
		this.refusalHandler = refusalHandler;
		this.rules = List.copyOf(rules);
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		IpwhoInfo info = look(request);
		request.setAttribute(IpwhoInfo.ATTRIBUTE, info);
		if (this.refusalHandler != null) {
			request.setAttribute(Rule.HANDLER_ATTRIBUTE, this.refusalHandler);
		}
		for (Rule rule : this.rules) {
			if (!rule.enforce(request, response)) {
				return;
			}
		}
		chain.doFilter(request, response);
	}

	private IpwhoInfo look(HttpServletRequest request) {
		if (this.skip != null && this.skip.skip(request)) {
			return IpwhoInfo.unanswered(null, "skipped");
		}
		IpwhoInfo info = this.client.lookup(
				(this.clientIp != null) ? this.clientIp.resolve(request) : request.getRemoteAddr());
		// A forwarded request with no public address usually means a proxy setting
		// is wrong, and then no visitor's country is ever known.
		if ("no_public_ip".equals(info.error())
				&& (request.getHeader("X-Forwarded-For") != null || request.getHeader("Forwarded") != null)
				&& this.client.firstNoPublicIpWarning()) {
			this.client.report(new IpwhoError("no_public_ip", 0,
					"ipwho: no public address for a forwarded request. Check your forwarded headers setting "
							+ "or IpwhoClientIpResolver."));
		}
		return info;
	}

}
