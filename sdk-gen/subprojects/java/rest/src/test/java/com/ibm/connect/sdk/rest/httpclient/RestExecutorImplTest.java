/* *************************************************** */
/*                                                     */
/* (C) Copyright IBM Corp. 2025                        */
/*                                                     */
/* *************************************************** */
package com.ibm.connect.sdk.rest.httpclient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.io.HttpClientResponseHandler;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * Tests {@link RestExecutorImpl} against a loopback {@link HttpServer}, so the tests need no network access.
 */
public class RestExecutorImplTest {
    private static final String POSTS_BODY = "[{\"userId\":1,\"id\":1}]";

    private HttpServer server;
    private String postsUrl;
    private final AtomicReference<String> lastQuery = new AtomicReference<>();
    private final AtomicReference<String> lastAccept = new AtomicReference<>();
    private final AtomicReference<String> lastMethod = new AtomicReference<>();

    @Before
    public void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/posts", exchange -> {
            lastMethod.set(exchange.getRequestMethod());
            lastQuery.set(exchange.getRequestURI().getRawQuery());
            lastAccept.set(exchange.getRequestHeaders().getFirst("Accept"));
            final byte[] body = POSTS_BODY.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            // A HEAD response must not carry a body; the length header still describes it
            final boolean head = "HEAD".equals(exchange.getRequestMethod());
            exchange.sendResponseHeaders(200, head ? -1 : body.length);
            if (!head) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        });
        server.start();
        postsUrl = "http://" + InetAddress.getLoopbackAddress().getHostAddress() + ":" + server.getAddress().getPort() + "/posts";
    }

    @After
    public void stopServer() {
        server.stop(0);
    }

    @Test
    public void testGetHttpCall() throws IOException {
        final HttpClientFactory.Builder httpBuilder = new HttpClientFactory.Builder();
        final RestExecutorImpl connector = new RestExecutorImpl(httpBuilder.buildFactory().build());
        final HttpClientResponseHandler<String> responseHandler = response -> {
            HttpEntity entity = response.getEntity();
            return entity != null
                    ? EntityUtils.toString(entity, StandardCharsets.UTF_8)
                    : null;
        };
        final String response = connector.executeRequest(
                "GET",
                postsUrl,
                Map.of("Accept", "application/json"),
                Map.of("userId", "1"),
                null, responseHandler
        );
        Assert.assertEquals(POSTS_BODY, response);
        Assert.assertEquals("GET", lastMethod.get());
        Assert.assertEquals("userId=1", lastQuery.get());
        Assert.assertEquals("application/json", lastAccept.get());
        connector.close();
    }

    @Test
    public void testHeadHttpCall() throws IOException {
        final HttpClientFactory.Builder httpBuilder = new HttpClientFactory.Builder();
        final RestExecutorImpl connector = new RestExecutorImpl(httpBuilder.buildFactory().build());
        final boolean response = connector.checkConnection(postsUrl);
        Assert.assertTrue(response);
        Assert.assertEquals("HEAD", lastMethod.get());
        connector.close();
    }
}
