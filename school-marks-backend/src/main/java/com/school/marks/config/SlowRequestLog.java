package com.school.marks.config;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.sql.DataSource;
import java.io.IOException;

/**
 * Writes one log line for any API request slower than 800 ms, with the database pool's state
 * at that moment, so a slow moment can be traced: "SLOW POST /api/fees/receipts 4210 ms 200 pool active=1 idle=4 waiting=0".
 * Nothing about the request body or the learner is logged.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SlowRequestLog extends OncePerRequestFilter {

    private static final long SLOW_MS = 800;
    private final DataSource dataSource;

    public SlowRequestLog(DataSource dataSource) { this.dataSource = dataSource; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(req, res);
        } finally {
            long ms = (System.nanoTime() - start) / 1_000_000;
            if (ms >= SLOW_MS) log.warn("SLOW {} {} {} ms {} {}", req.getMethod(), req.getRequestURI(), ms, res.getStatus(), pool());
        }
    }

    private String pool() {
        try {
            if (dataSource instanceof HikariDataSource h) {
                HikariPoolMXBean p = h.getHikariPoolMXBean();
                if (p != null) return "pool active=" + p.getActiveConnections() + " idle=" + p.getIdleConnections()
                        + " waiting=" + p.getThreadsAwaitingConnection();
            }
        } catch (Exception ignored) { }
        return "";
    }
}
