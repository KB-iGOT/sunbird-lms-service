package org.sunbird.actor.search;

import static akka.testkit.JavaTestKit.duration;
import static org.powermock.api.mockito.PowerMockito.mock;
import static org.powermock.api.mockito.PowerMockito.when;

import akka.actor.ActorRef;
import akka.actor.ActorSystem;
import akka.actor.Props;
import akka.testkit.javadsl.TestKit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mockito;
import org.powermock.api.mockito.PowerMockito;
import org.powermock.core.classloader.annotations.PowerMockIgnore;
import org.powermock.core.classloader.annotations.PrepareForTest;
import org.powermock.modules.junit4.PowerMockRunner;
import org.sunbird.keys.JsonKey;
import org.sunbird.operations.ActorOperations;
import org.sunbird.request.Request;
import org.sunbird.response.Response;
import org.sunbird.service.organisation.impl.OrgServiceImpl;
import org.sunbird.service.user.impl.UserServiceImpl;
import org.sunbird.telemetry.util.TelemetryWriter;
import org.sunbird.util.Util;
import org.sunbird.util.UserUtility;

@RunWith(PowerMockRunner.class)
@PrepareForTest({
  UserServiceImpl.class,
  OrgServiceImpl.class,
  UserUtility.class,
  Util.class,
  TelemetryWriter.class
})
@PowerMockIgnore({
  "javax.management.*",
  "javax.net.ssl.*",
  "javax.security.*",
  "jdk.internal.reflect.*",
  "javax.crypto.*"
})
public class SearchHandlerActorTelemetryTest {

  private static final ActorSystem system = ActorSystem.create("system");
  private static final Props props = Props.create(SearchHandlerActor.class);

  private CountDownLatch telemetryWritten;
  private AtomicReference<Request> telemetryRequest;

  @Before
  public void setUp() throws Exception {
    PowerMockito.mockStatic(UserServiceImpl.class);
    UserServiceImpl userService = mock(UserServiceImpl.class);
    when(UserServiceImpl.getInstance()).thenReturn(userService);
    List<Map<String, Object>> users = new ArrayList<>();
    for (String userId : List.of("user-1", "user-2")) {
      Map<String, Object> user = new HashMap<>();
      user.put(JsonKey.USER_ID, userId);
      users.add(user);
    }
    Map<String, Object> result = new HashMap<>();
    result.put(JsonKey.CONTENT, users);
    result.put(JsonKey.COUNT, 36L);
    when(userService.searchUser(Mockito.any(), Mockito.any())).thenReturn(result);

    PowerMockito.mockStatic(OrgServiceImpl.class);
    when(OrgServiceImpl.getInstance()).thenReturn(mock(OrgServiceImpl.class));
    PowerMockito.mockStatic(UserUtility.class);
    PowerMockito.mockStatic(Util.class);
    when(Util.getUserDefaultValue()).thenReturn(new HashMap<>());

    telemetryWritten = new CountDownLatch(1);
    telemetryRequest = new AtomicReference<>();
    PowerMockito.mockStatic(TelemetryWriter.class);
    PowerMockito.doAnswer(
            invocation -> {
              telemetryRequest.set(invocation.getArgument(0));
              telemetryWritten.countDown();
              return null;
            })
        .when(TelemetryWriter.class, "write", Mockito.any(Request.class));
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> sendAndGetTelemetryParams(Request request) throws Exception {
    TestKit probe = new TestKit(system);
    ActorRef subject = system.actorOf(props);
    subject.tell(request, probe.getRef());
    probe.expectMsgClass(duration("10 second"), Response.class);
    Assert.assertTrue(telemetryWritten.await(10, TimeUnit.SECONDS));
    return (Map<String, Object>) telemetryRequest.get().getRequest().get(JsonKey.PARAMS);
  }

  @Test
  public void userPublicSearchSendsRequestCdataInTelemetry() throws Exception {
    Map<String, Object> cdata = new HashMap<>();
    cdata.put(JsonKey.ID, "session-1");
    cdata.put(JsonKey.TYPE, "global-search-people");
    Map<String, Object> filters = new HashMap<>();
    filters.put(JsonKey.STATUS, 1);
    Map<String, Object> searchQuery = new HashMap<>();
    searchQuery.put(JsonKey.FILTERS, filters);
    searchQuery.put(JsonKey.CDATA, cdata);
    searchQuery.put(JsonKey.QUERY, "ai");
    Request request = new Request();
    request.setOperation(ActorOperations.USER_PUBLIC_SEARCH.getValue());
    request.setRequest(searchQuery);
    request.setContext(new HashMap<>());

    Map<String, Object> params = sendAndGetTelemetryParams(request);

    Assert.assertEquals(List.of(cdata), params.get(JsonKey.CDATA));
    Assert.assertFalse(searchQuery.containsKey(JsonKey.CDATA));
    Assert.assertEquals("ai", params.get(JsonKey.QUERY));
    Assert.assertEquals(36L, params.get(JsonKey.SIZE));
    Assert.assertEquals(filters, params.get(JsonKey.FILTERS));
    Assert.assertEquals(
        List.of(Map.of(JsonKey.IDENTIFIER, "user-1"), Map.of(JsonKey.IDENTIFIER, "user-2")),
        params.get(JsonKey.TOPN));
  }

  @Test
  public void userAutoSearchSendsTelemetryWithoutCdata() throws Exception {
    Map<String, Object> searchQuery = new HashMap<>();
    searchQuery.put(JsonKey.KEY, "ram");
    Request request = new Request();
    request.setOperation(ActorOperations.USER_AUTO_SEARCH.getValue());
    request.setRequest(searchQuery);
    request.setContext(new HashMap<>());

    Map<String, Object> params = sendAndGetTelemetryParams(request);

    Assert.assertFalse(params.containsKey(JsonKey.CDATA));
  }
}
