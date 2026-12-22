package org.sunbird.actor.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.powermock.api.mockito.PowerMockito.mock;
import static org.powermock.api.mockito.PowerMockito.when;

import akka.actor.ActorSystem;
import akka.actor.Props;
import akka.testkit.TestActorRef;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mockito;
import org.powermock.api.mockito.PowerMockito;
import org.powermock.core.classloader.annotations.PowerMockIgnore;
import org.powermock.core.classloader.annotations.PrepareForTest;
import org.powermock.modules.junit4.PowerMockRunner;
import org.powermock.reflect.Whitebox;
import org.sunbird.cassandraimpl.CassandraOperationImpl;
import org.sunbird.common.ElasticSearchRestHighImpl;
import org.sunbird.common.factory.EsClientFactory;
import org.sunbird.helper.ServiceFactory;
import org.sunbird.keys.JsonKey;
import org.sunbird.logging.LoggerUtil;
import org.sunbird.request.RequestContext;
import org.sunbird.util.PropertiesCache;

/** Public user search: org-role step with no organisations, and the opt-in query fields. */
@RunWith(PowerMockRunner.class)
@PrepareForTest({ServiceFactory.class, EsClientFactory.class})
@PowerMockIgnore({
  "javax.management.*",
  "javax.net.ssl.*",
  "javax.security.*",
  "jdk.internal.reflect.*",
  "javax.crypto.*"
})
public class SearchHandlerActorPublicSearchTest {

  private static ActorSystem system;
  private SearchHandlerActor actor;
  private LoggerUtil logger;

  @BeforeClass
  public static void startSystem() {
    system = ActorSystem.create("publicSearchTest");
  }

  @AfterClass
  public static void stopSystem() {
    system.terminate();
  }

  @Before
  public void setUp() {
    PowerMockito.mockStatic(ServiceFactory.class);
    when(ServiceFactory.getInstance()).thenReturn(mock(CassandraOperationImpl.class));
    PowerMockito.mockStatic(EsClientFactory.class);
    when(EsClientFactory.getInstance(Mockito.anyString()))
        .thenReturn(mock(ElasticSearchRestHighImpl.class));
    TestActorRef<SearchHandlerActor> ref =
        TestActorRef.create(system, Props.create(SearchHandlerActor.class));
    actor = ref.underlyingActor();
    logger = mock(LoggerUtil.class);
    Whitebox.setInternalState(actor, "logger", logger);
  }

  @After
  public void resetConfig() {
    PropertiesCache.getInstance().saveConfigProperty(JsonKey.USER_PUBLIC_SEARCH_QUERY_FIELDS, "");
  }

  private Map<String, Object> userWithRole(List<Map<String, Object>> organisations) {
    Map<String, String> scope = new HashMap<>();
    scope.put(JsonKey.ORGANISATION_ID, "org-1");
    List<Map<String, String>> scopes = new ArrayList<>();
    scopes.add(scope);
    Map<String, Object> role = new HashMap<>();
    role.put(JsonKey.ROLE, "PUBLIC");
    role.put(JsonKey.SCOPE, scopes);
    List<Map<String, Object>> roles = new ArrayList<>();
    roles.add(role);
    Map<String, Object> user = new HashMap<>();
    user.put(JsonKey.ROLES, roles);
    if (organisations != null) {
      user.put(JsonKey.ORGANISATIONS, organisations);
    }
    return user;
  }

  @Test
  public void orgLevelRole_noOrganisations_noErrorLogged() throws Exception {
    Map<String, Object> user = userWithRole(null);

    Whitebox.invokeMethod(
        actor, "updateUserSearchResponseWithOrgLevelRole", user, new RequestContext());

    assertEquals(new ArrayList<>(), user.get(JsonKey.ROLES));
    Mockito.verify(logger, Mockito.never())
        .error(Mockito.any(RequestContext.class), Mockito.anyString(), Mockito.any(Throwable.class));
  }

  @Test
  public void orgLevelRole_withOrganisations_rolesMovedToTheirOrg() throws Exception {
    Map<String, Object> org = new HashMap<>();
    org.put(JsonKey.ORGANISATION_ID, "org-1");
    List<Map<String, Object>> orgs = new ArrayList<>();
    orgs.add(org);
    Map<String, Object> user = userWithRole(orgs);

    Whitebox.invokeMethod(
        actor, "updateUserSearchResponseWithOrgLevelRole", user, new RequestContext());

    assertEquals(Arrays.asList("PUBLIC"), org.get(JsonKey.ROLES));
    assertEquals(new ArrayList<>(), user.get(JsonKey.ROLES));
  }

  @Test
  public void queryFields_configured_appliedTrimmed() throws Exception {
    PropertiesCache.getInstance()
        .saveConfigProperty(JsonKey.USER_PUBLIC_SEARCH_QUERY_FIELDS, "firstName, rootOrgName ,");
    Map<String, Object> query = new HashMap<>();

    Whitebox.invokeMethod(actor, "setPublicSearchQueryFields", query);

    assertEquals(Arrays.asList("firstName", "rootOrgName"), query.get(JsonKey.QUERY_FIELDS));
  }

  @Test
  public void queryFields_emptyConfig_unchanged() throws Exception {
    Map<String, Object> query = new HashMap<>();

    Whitebox.invokeMethod(actor, "setPublicSearchQueryFields", query);

    assertFalse(query.containsKey(JsonKey.QUERY_FIELDS));
  }

  @Test
  public void queryFields_requestOwnFields_kept() throws Exception {
    PropertiesCache.getInstance()
        .saveConfigProperty(JsonKey.USER_PUBLIC_SEARCH_QUERY_FIELDS, "firstName");
    Map<String, Object> query = new HashMap<>();
    List<String> own = Arrays.asList("username");
    query.put(JsonKey.QUERY_FIELDS, own);

    Whitebox.invokeMethod(actor, "setPublicSearchQueryFields", query);

    assertTrue(own == query.get(JsonKey.QUERY_FIELDS));
  }
}
