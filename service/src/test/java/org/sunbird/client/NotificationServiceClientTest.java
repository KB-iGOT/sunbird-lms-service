package org.sunbird.client;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.sunbird.exception.ProjectCommonException;
import org.sunbird.http.HttpClientUtil;
import org.sunbird.keys.JsonKey;
import org.sunbird.request.Request;
import org.sunbird.request.RequestContext;
import org.sunbird.response.Response;
import org.sunbird.util.PropertiesCache;

/** readV1Notification against a real local server: feed parsed, slow upstream cut off. */
public class NotificationServiceClientTest {

  private static final String FEED =
      "{\"result\":{\"feeds\":[{\"id\":\"f1\",\"userId\":\"u1\",\"category\":\"Notification\"}]}}";
  private static HttpServer server;
  private static volatile long delayMs;

  @BeforeClass
  public static void startServer() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/private/v1/notification/feed/read",
        exchange -> {
          try {
            Thread.sleep(delayMs);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          byte[] bytes = FEED.getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, bytes.length);
          try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
          } catch (java.io.IOException e) {
            // client already gave up
          }
        });
    server.setExecutor(Executors.newCachedThreadPool());
    server.start();
    PropertiesCache props = PropertiesCache.getInstance();
    props.saveConfigProperty(
        JsonKey.NOTIFICATION_SERVICE_BASE_URL, "http://127.0.0.1:" + server.getAddress().getPort());
    props.saveConfigProperty(JsonKey.NOTIFICATION_SERVICE_READ_TIMEOUT_MS, "300");
    HttpClientUtil.getInstance();
  }

  @AfterClass
  public static void stopServer() {
    server.stop(0);
    PropertiesCache.getInstance().saveConfigProperty(JsonKey.NOTIFICATION_SERVICE_READ_TIMEOUT_MS, "3000");
  }

  private Request feedRequest() {
    Map<String, Object> req = new HashMap<>();
    req.put(JsonKey.USER_ID, "u1");
    Request request = new Request();
    request.setRequest(req);
    return request;
  }

  @Test
  public void readV1Notification_returnsFeeds() {
    delayMs = 0;
    Response response =
        new NotificationServiceClient().readV1Notification(feedRequest(), new RequestContext());
    List<?> feeds = (List<?>) response.getResult().get(JsonKey.FEEDS);
    assertEquals(1, feeds.size());
  }

  @Test
  public void readV1Notification_slowUpstream_failsFastWithServerError() {
    delayMs = 5000;
    long start = System.currentTimeMillis();
    try {
      new NotificationServiceClient().readV1Notification(feedRequest(), new RequestContext());
      fail("expected ProjectCommonException");
    } catch (ProjectCommonException e) {
      long tookMs = System.currentTimeMillis() - start;
      // 300 ms read timeout; the upstream would take 5 s
      assertTrue("took " + tookMs + " ms", tookMs < 2500);
    }
  }
}
