package org.sunbird.http;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/** Calls a real local HTTP server, so the timeouts are exercised and not mocked. */
public class HttpClientUtilTimeoutTest {

  private static final String BODY = "{\"ok\":true}";
  private static HttpServer server;
  private static String baseUrl;

  @BeforeClass
  public static void startServer() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/fast", exchange -> reply(exchange, 0));
    server.createContext("/slow", exchange -> reply(exchange, 2000));
    server.createContext("/slower", exchange -> reply(exchange, 5000));
    server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
    server.start();
    baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    HttpClientUtil.getInstance();
  }

  private static void reply(com.sun.net.httpserver.HttpExchange exchange, long delayMs)
      throws java.io.IOException {
    try {
      Thread.sleep(delayMs);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    byte[] bytes = BODY.getBytes(StandardCharsets.UTF_8);
    exchange.sendResponseHeaders(200, bytes.length);
    try (OutputStream os = exchange.getResponseBody()) {
      os.write(bytes);
    } catch (java.io.IOException e) {
      // client already gave up (timeout test)
    }
  }

  @AfterClass
  public static void stopServer() {
    server.stop(0);
  }

  @Test
  public void getWithTimeouts_fastUpstream_returnsBody() {
    String res =
        HttpClientUtil.get(baseUrl + "/fast", Collections.emptyMap(), null, 1000, 1000);
    assertEquals(BODY, res);
  }

  @Test
  public void getWithTimeouts_slowUpstream_givesUpAfterReadTimeout() {
    long start = System.currentTimeMillis();
    String res = HttpClientUtil.get(baseUrl + "/slower", Collections.emptyMap(), null, 1000, 300);
    long tookMs = System.currentTimeMillis() - start;
    assertEquals("", res);
    // 300 ms read timeout; the upstream would take 5 s
    assertTrue("took " + tookMs + " ms", tookMs < 2500);
  }

  @Test
  public void getWithoutTimeouts_unchanged_waitsForSlowUpstream() {
    String res = HttpClientUtil.get(baseUrl + "/slow", Collections.emptyMap(), null);
    assertEquals(BODY, res);
  }
}
