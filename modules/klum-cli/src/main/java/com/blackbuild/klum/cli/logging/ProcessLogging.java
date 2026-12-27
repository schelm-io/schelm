// SPDX-License-Identifier: Apache-2.0
package com.blackbuild.klum.cli.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import org.slf4j.LoggerFactory;
import org.slf4j.bridge.SLF4JBridgeHandler;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns console logging for a standalone JVM. Startup selects Logback,
 * loads a bundled silent configuration, installs a UTF-8 stderr appender
 * and JUL bridge, and suppresses ambient HTTP client and JSSE wire logging for
 * transports initialized afterward. The initial console level is ERROR until
 * the caller selects a diagnostic level.
 *
 * <p>It writes JVM-global properties and logging configuration. Construct it
 * once, before the application initializes logging or HTTP/TLS transports.
 * Closing uninstalls the bridge and stops the Logback context while leaving
 * stderr open. The original properties and JUL configuration are not restored,
 * and construction cannot be repeated in the same process.
 *
 * <p>Standalone callers supply Logback and the JUL-to-SLF4J bridge on the
 * runtime classpath. Hosts that already own logging do not call this bootstrap.
 */
public final class ProcessLogging implements AutoCloseable {
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private final LoggerContext context;
    private final OutputStreamAppender<ILoggingEvent> appender;
    private final PatternLayoutEncoder encoder;

    /**
     * Installs process logging on the supplied stderr stream.
     * @param stderr caller-owned console stream
     * @throws Exception if provider discovery or logging initialization fails
     */
    public ProcessLogging(PrintStream stderr) throws Exception {
        if (!STARTED.compareAndSet(false, true)) throw new IllegalStateException("Executable logging already started");
        // Inspect names without constructing arbitrary providers (or letting SLF4J print their names).
        ClassLoader loader = ProcessLogging.class.getClassLoader();
        var names = new java.util.HashSet<String>();
        for (var url : Collections.list(loader.getResources("META-INF/services/org.slf4j.spi.SLF4JServiceProvider"))) {
            try (var input = url.openStream()) {
                new String(input.readAllBytes(), StandardCharsets.UTF_8).lines()
                        .map(line -> line.split("#", 2)[0].trim()).filter(line -> !line.isEmpty()).forEach(names::add);
            }
        }
        if (!names.equals(Set.of("ch.qos.logback.classic.spi.LogbackServiceProvider"))
                || loader.getResource("org/slf4j/impl/StaticLoggerBinder.class") != null)
            throw new IllegalStateException("Unexpected logging provider");
        var configurators = new java.util.HashSet<String>();
        for (var url : Collections.list(loader.getResources("META-INF/services/ch.qos.logback.classic.spi.Configurator"))) {
            try (var input = url.openStream()) {
                new String(input.readAllBytes(), StandardCharsets.UTF_8).lines()
                        .map(line -> line.split("#", 2)[0].trim()).filter(line -> !line.isEmpty()).forEach(configurators::add);
            }
        }
        if (!configurators.isEmpty())
            throw new IllegalStateException("Unexpected logging configurator");
        // The executable owns transport diagnostics. Ambient JDK wire logging can print headers
        // directly, before an exception reaches our credential-owned technical boundary.
        System.clearProperty("javax.net.debug");
        System.setProperty("jdk.httpclient.HttpClient.log", "");
        System.setProperty("jdk.internal.httpclient.debug", "false");
        System.setProperty("jdk.internal.httpclient.websocket.debug", "false");
        System.setProperty("logback.statusListenerClass", "ch.qos.logback.core.status.NopStatusListener");
        var silentConfig = ProcessLogging.class.getResource("process-logback.xml");
        System.setProperty("logback.configurationFile", java.util.Objects.requireNonNull(silentConfig).toExternalForm());
        // Ignore ambient SLF4J/Logback selection; this executable owns its configuration.
        System.setProperty("slf4j.provider", "ch.qos.logback.classic.spi.LogbackServiceProvider");
        System.setProperty("slf4j.internal.verbosity", "ERROR");
        System.setProperty("org.jboss.logging.provider", "slf4j");
        System.setProperty("java.util.logging.config.class", ProcessJulConfiguration.class.getName());
        context = (LoggerContext) LoggerFactory.getILoggerFactory();
        // An already configured context belongs to a different host.
        if (context.getLoggerList().stream().anyMatch(logger -> logger.iteratorForAppenders().hasNext()))
            throw new IllegalStateException("Logging already configured");
        appender = new OutputStreamAppender<>();
        appender.setContext(context);
        appender.setName("klum-cli-stderr");
        appender.setOutputStream(new java.io.FilterOutputStream(stderr) {
            @Override public void write(byte[] bytes, int offset, int length) { stderr.write(bytes, offset, length); }
            @Override public void close() throws java.io.IOException { flush(); }
        });
        encoder = new PatternLayoutEncoder();
        encoder.setContext(context);
        encoder.setCharset(StandardCharsets.UTF_8);
        // Bootstrap is silent until the semantic level is selected; no semantic INFO copy here.
        encoder.setPattern("%level %msg%n%nopex");
        encoder.start();
        appender.setEncoder(encoder);
        appender.start();
        context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).addAppender(appender);
        select("ERROR"); // Until parsing selects a level, startup must stay silent.
        java.util.logging.LogManager.getLogManager().reset();
        SLF4JBridgeHandler.install();
        for (String transport : Set.of("jdk.internal.httpclient", "jdk.httpclient.HttpClient", "java.net.http")) {
            context.getLogger(transport).setLevel(Level.OFF);
            java.util.logging.Logger.getLogger(transport).setLevel(java.util.logging.Level.OFF);
        }
        java.util.logging.Logger.getLogger("").setLevel(java.util.logging.Level.ALL);
    }

    /**
     * Sets the root level and console format. DEBUG and TRACE include an
     * abbreviated logger name for every event. Exception traces are emitted
     * separately by the host's diagnostic boundary.
     * @param level uppercase Logback diagnostic level
     */
    public void select(String level) {
        Level selected = Level.valueOf(level);
        encoder.stop();
        // Formatting is selected for the entire console, never from each event's own severity.
        encoder.setPattern(selected.isGreaterOrEqual(Level.INFO)
                ? "%level %msg%n%nopex" : "%level %logger{36} - %msg%n%nopex");
        encoder.start();
        context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).setLevel(selected);
    }
    /** Stops the owned logging context and bridge, leaving stderr open. */
    @Override public void close() {
        SLF4JBridgeHandler.uninstall();
        appender.stop();
        context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).detachAppender(appender);
        // The wrapper flushes without closing the process stderr sink.
        context.stop();
    }

}
