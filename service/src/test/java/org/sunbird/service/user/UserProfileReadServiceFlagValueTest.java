package org.sunbird.service.user;

import static org.powermock.api.mockito.PowerMockito.mock;
import static org.powermock.api.mockito.PowerMockito.when;

import java.util.HashMap;
import java.util.Map;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.powermock.api.mockito.PowerMockito;
import org.powermock.core.classloader.annotations.PowerMockIgnore;
import org.powermock.core.classloader.annotations.PrepareForTest;
import org.powermock.modules.junit4.PowerMockRunner;
import org.powermock.reflect.Whitebox;
import org.sunbird.cassandra.CassandraOperation;
import org.sunbird.helper.ServiceFactory;
import org.sunbird.keys.JsonKey;

/** addFlagValue in the v2 user read: a missing flagsValue must not fail the read. */
@RunWith(PowerMockRunner.class)
@PrepareForTest({ServiceFactory.class})
@PowerMockIgnore({
  "javax.management.*",
  "javax.net.ssl.*",
  "javax.security.*",
  "jdk.internal.reflect.*",
  "javax.crypto.*"
})
public class UserProfileReadServiceFlagValueTest {

  private Map<String, Object> flagsFor(Object flagsValue) throws Exception {
    PowerMockito.mockStatic(ServiceFactory.class);
    when(ServiceFactory.getInstance()).thenReturn(mock(CassandraOperation.class));
    Map<String, Object> user = new HashMap<>();
    user.put(JsonKey.FLAGS_VALUE, flagsValue);
    Whitebox.invokeMethod(new UserProfileReadService(), "addFlagValue", user);
    return user;
  }

  @Test
  public void nullFlagsIsNotStateValidated() throws Exception {
    Assert.assertEquals(false, flagsFor(null).get(JsonKey.STATE_VALIDATED));
  }

  @Test
  public void zeroIsNotStateValidated() throws Exception {
    Assert.assertEquals(false, flagsFor(0).get(JsonKey.STATE_VALIDATED));
  }

  @Test
  public void fourIsStateValidated() throws Exception {
    Assert.assertEquals(true, flagsFor(4).get(JsonKey.STATE_VALIDATED));
  }
}
