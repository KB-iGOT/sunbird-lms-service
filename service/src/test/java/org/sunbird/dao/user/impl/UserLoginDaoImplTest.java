package org.sunbird.dao.user.impl;

import static org.powermock.api.mockito.PowerMockito.mock;
import static org.powermock.api.mockito.PowerMockito.when;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mockito;
import org.powermock.api.mockito.PowerMockito;
import org.powermock.core.classloader.annotations.PowerMockIgnore;
import org.powermock.core.classloader.annotations.PrepareForTest;
import org.powermock.modules.junit4.PowerMockRunner;
import org.powermock.reflect.Whitebox;
import org.sunbird.cassandra.CassandraOperation;
import org.sunbird.helper.ServiceFactory;
import org.sunbird.keys.JsonKey;
import org.sunbird.request.RequestContext;

@RunWith(PowerMockRunner.class)
@PrepareForTest({ServiceFactory.class})
@PowerMockIgnore({
  "javax.management.*",
  "javax.net.ssl.*",
  "javax.security.*",
  "jdk.internal.reflect.*",
  "javax.crypto.*"
})
public class UserLoginDaoImplTest {

  @Test
  public void insertUserLogin_setsLastLoginOnly() {
    PowerMockito.mockStatic(ServiceFactory.class);
    CassandraOperation cassandra = mock(CassandraOperation.class);
    when(ServiceFactory.getInstance()).thenReturn(cassandra);
    Whitebox.setInternalState(UserLoginDaoImpl.class, "userLoginDao", (Object) null);
    Map<String, Object> user = new HashMap<>();
    user.put(JsonKey.USER_ID, "user-1");

    UserLoginDaoImpl.getInstance().insertUserLogin(user, new RequestContext());

    Mockito.verify(cassandra)
        .insertRecord(
            Mockito.eq(JsonKey.SUNBIRD),
            Mockito.eq(JsonKey.USER_LOGIN),
            Mockito.argThat(
                (Map<String, Object> m) ->
                    "user-1".equals(m.get(JsonKey.CONSENT_USER_ID))
                        && m.get(JsonKey.LAST_LOGIN) != null
                        && !m.containsKey(JsonKey.FIRST_LOGIN)),
            Mockito.any());
    Whitebox.setInternalState(UserLoginDaoImpl.class, "userLoginDao", (Object) null);
  }
}
