package org.sunbird.actor.search;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Assert;
import org.junit.Test;
import org.sunbird.keys.JsonKey;

public class SearchHandlerActorCdataTest {

  @Test
  public void testGetCdata() {
    Map<String, Object> valid = new HashMap<>();
    valid.put(JsonKey.ID, "session-1");
    valid.put(JsonKey.TYPE, "global-search");
    Map<String, Object> blankId = new HashMap<>();
    blankId.put(JsonKey.ID, "");
    blankId.put(JsonKey.TYPE, "global-search");
    Map<String, Object> missingType = new HashMap<>();
    missingType.put(JsonKey.ID, "session-2");

    List<Map<String, Object>> fromObject = SearchHandlerActor.getCdata(valid);
    Assert.assertEquals(1, fromObject.size());
    Assert.assertEquals(valid, fromObject.get(0));

    List<Object> list = new ArrayList<>();
    list.add(valid);
    list.add(blankId);
    list.add(missingType);
    list.add("invalid");
    List<Map<String, Object>> fromList = SearchHandlerActor.getCdata(list);
    Assert.assertEquals(1, fromList.size());
    Assert.assertEquals(valid, fromList.get(0));

    Assert.assertTrue(SearchHandlerActor.getCdata(null).isEmpty());
    Assert.assertTrue(SearchHandlerActor.getCdata("invalid").isEmpty());
  }

  @Test
  public void testGenerateTopnResultListsEveryUserId() {
    Map<String, Object> publicUser = new HashMap<>();
    publicUser.put(JsonKey.USER_ID, "user-1");
    Map<String, Object> fullUser = new HashMap<>();
    fullUser.put(JsonKey.ID, "user-2");
    Map<String, Object> blankUser = new HashMap<>();
    blankUser.put(JsonKey.USER_ID, "");
    List<Map<String, Object>> users = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      users.add(publicUser);
    }
    users.add(fullUser);
    users.add(blankUser);
    users.add(new HashMap<>());
    Map<String, Object> result = new HashMap<>();
    result.put(JsonKey.CONTENT, users);

    List<Map<String, Object>> topn = SearchHandlerActor.generateTopnResult(result);

    Assert.assertEquals(7, topn.size());
    Assert.assertEquals(Map.of(JsonKey.IDENTIFIER, "user-1"), topn.get(0));
    Assert.assertEquals(Map.of(JsonKey.IDENTIFIER, "user-2"), topn.get(6));
    Assert.assertTrue(SearchHandlerActor.generateTopnResult(new HashMap<>()).isEmpty());
  }
}
