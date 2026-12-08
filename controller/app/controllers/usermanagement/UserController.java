package controllers.usermanagement;

import akka.actor.ActorRef;
import com.fasterxml.jackson.core.JsonProcessingException;
import controllers.BaseController;
import controllers.usermanagement.validator.UserGetRequestValidator;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import javax.inject.Inject;
import javax.inject.Named;

import org.apache.commons.lang3.StringUtils;
import org.sunbird.actor.user.validator.UserRequestValidator;
import org.sunbird.auth.verifier.AccessTokenValidator;
import org.sunbird.exception.ProjectCommonException;
import org.sunbird.exception.ResponseCode;
import org.sunbird.keys.JsonKey;
import org.sunbird.operations.ActorOperations;
import org.sunbird.request.Request;
import org.sunbird.util.DataCacheHandler;
import org.sunbird.util.ProjectUtil;
import org.sunbird.validator.BaseRequestValidator;
import play.api.libs.json.Json;
import play.mvc.Http;
import play.mvc.Result;
import util.Attrs;
import util.Common;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;

public class UserController extends BaseController {

  @Inject
  @Named("sso_user_create_actor")
  private ActorRef ssoUserCreateActor;

  @Inject
  @Named("ssu_user_create_actor")
  private ActorRef ssuUserCreateActor;

  @Inject
  @Named("managed_user_actor")
  private ActorRef managedUserActor;

  @Inject
  @Named("user_update_actor")
  private ActorRef userUpdateActor;

  @Inject
  @Named("user_profile_read_actor")
  private ActorRef userProfileReadActor;

  @Inject
  @Named("search_handler_actor")
  private ActorRef searchHandlerActor;

  @Inject
  @Named("user_lookup_actor")
  private ActorRef userLookupActor;

  @Inject
  @Named("check_user_exist_actor")
  private ActorRef checkUserExistActor;

  @Inject
  @Named("user_self_declaration_management_actor")
  private ActorRef userSelfDeclarationManagementActor;

  private final ObjectMapper mapper = new ObjectMapper();

  public CompletionStage<Result> createUser(Http.Request httpRequest) {
    return handleRequest(
        ssoUserCreateActor,
        ActorOperations.CREATE_USER.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          request.getRequest().put("sync", true);
          new UserRequestValidator().validateCreateUserRequest(request);
          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

  public CompletionStage<Result> createSSOUser(Http.Request httpRequest) {
    return handleRequest(
        ssoUserCreateActor,
        ActorOperations.CREATE_SSO_USER.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          request.getRequest().put("sync", true);
          new UserRequestValidator().validateCreateUserRequest(request);
          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

  public CompletionStage<Result> createUserV3(Http.Request httpRequest) {
    return handleRequest(
        ssuUserCreateActor,
        ActorOperations.CREATE_USER_V3.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          new UserRequestValidator().validateUserCreateV3(request);
          request.getContext().put(JsonKey.VERSION, JsonKey.VERSION_3);
          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

  public CompletionStage<Result> createSSUUser(Http.Request httpRequest) {
    return handleRequest(
        ssuUserCreateActor,
        ActorOperations.CREATE_SSU_USER.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          new UserRequestValidator().validateUserCreateV3(request);
          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

  public CompletionStage<Result> createUserV4(Http.Request httpRequest) {
    return handleRequest(
        managedUserActor,
        ActorOperations.CREATE_USER_V4.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          new UserRequestValidator().validateUserCreateV4(request);
          request.getContext().put(JsonKey.VERSION, JsonKey.VERSION_4);
          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

  public CompletionStage<Result> createManagedUser(Http.Request httpRequest) {
    return handleRequest(
        managedUserActor,
        ActorOperations.CREATE_MANAGED_USER.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          new UserRequestValidator().validateUserCreateV4(request);
          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

    public CompletionStage<Result> createUserV5(Http.Request httpRequest) throws JsonProcessingException {
        Map<String, Object> requestMap = new ObjectMapper().readValue(
                httpRequest.body().asJson().toString(), Map.class);
        Map<String, Object> userMap = (Map<String, Object>) requestMap.get(JsonKey.REQUEST);
        userMap.put(JsonKey.SOURCE_CREATION_TYPE, JsonKey.SINGLE_USER_CREATE);
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode requestMapJsonNode = objectMapper.valueToTree(requestMap);
        return handleRequest(
                ssoUserCreateActor,
                ActorOperations.CREATE_USER_V5.getValue(),
                requestMapJsonNode,
                req -> {
                    Request request = (Request) req;
                    request.getRequest().put("sync", true);
                    new UserRequestValidator().validateUserCreateV5(request);
                    request.getContext().put(JsonKey.VERSION, JsonKey.VERSION_4);
                    return null;
                },
                null,
                null,
                true,
                httpRequest);
    }

    public CompletionStage<Result> selfRegisterUserV5(Http.Request httpRequest) throws JsonProcessingException {
        Map<String, Object> requestMap = new ObjectMapper().readValue(
                httpRequest.body().asJson().toString(), Map.class);
        Map<String, Object> userMap = (Map<String, Object>) requestMap.get(JsonKey.REQUEST);
        userMap.put(JsonKey.SOURCE_CREATION_TYPE, JsonKey.SELF_REGISTER_USER);
        if (!requestMap.containsKey(JsonKey.REQUEST)) {
            requestMap = Map.of(JsonKey.REQUEST, requestMap);
        }
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode requestMapJsonNode = objectMapper.valueToTree(requestMap);
        return handleRequest(
                ssoUserCreateActor,
                ActorOperations.SELF_REGISTER_USERS_V5.getValue(),
                requestMapJsonNode,
                req -> {
                    Request request = (Request) req;
                    request.getRequest().put("sync", true);
                    new UserRequestValidator().validateUserCreateV5(request);
                    request.getContext().put(JsonKey.VERSION, JsonKey.VERSION_4);
                    return null;
                },
                null,
                null,
                true,
                httpRequest);
    }

    public CompletionStage<Result> customRegisterUserV5(Http.Request httpRequest) throws JsonProcessingException {
        Map<String, Object> requestMap = new ObjectMapper().readValue(
                httpRequest.body().asJson().toString(), Map.class);
        Map<String, Object> userMap = (Map<String, Object>) requestMap.get(JsonKey.REQUEST);
        userMap.put(JsonKey.SOURCE_CREATION_TYPE, JsonKey.CUSTOM_REGISTER_USER);
        if (!requestMap.containsKey(JsonKey.REQUEST)) {
            requestMap = Map.of(JsonKey.REQUEST, requestMap);
        }
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode requestMapJsonNode = objectMapper.valueToTree(requestMap);
        return handleRequest(
                ssoUserCreateActor,
                ActorOperations.CUSTOM_REGISTER_USER_V5.getValue(),
                requestMapJsonNode,
                req -> {
                    Request request = (Request) req;
                    request.getRequest().put("sync", true);
                    new UserRequestValidator().validateUserCreateV5(request);
                    request.getContext().put(JsonKey.VERSION, JsonKey.VERSION_4);
                    return null;
                },
                null,
                null,
                true,
                httpRequest);
    }

    public CompletionStage<Result> bulkCreateUserV5(Http.Request httpRequest) throws JsonProcessingException {
        Map<String, Object> requestMap = new ObjectMapper().readValue(
                httpRequest.body().asJson().toString(), Map.class);
        Map<String, Object> userMap = (Map<String, Object>) requestMap.get(JsonKey.REQUEST);
        userMap.put(JsonKey.SOURCE_CREATION_TYPE, JsonKey.BULK_USER_CREATE);
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode requestMapJsonNode = objectMapper.valueToTree(requestMap);
        return handleRequest(
                ssoUserCreateActor,
                ActorOperations.BULK_CREATE_USER_V5.getValue(),
                requestMapJsonNode,
                req -> {
                    Request request = (Request) req;
                    request.getRequest().put("sync", true);
                    new UserRequestValidator().validateUserCreateV5(request);
                    request.getContext().put(JsonKey.VERSION, JsonKey.VERSION_4);
                    return null;
                },
                null,
                null,
                true,
                httpRequest);
    }

    public CompletionStage<Result> bulkCreateVolunteerUserV5(Http.Request httpRequest) throws JsonProcessingException {
        Map<String, Object> requestMap = new ObjectMapper().readValue(
                httpRequest.body().asJson().toString(), Map.class);
        Map<String, Object> userMap = (Map<String, Object>) requestMap.get(JsonKey.REQUEST);
        Optional<String> authUserOrgId =
                httpRequest.getHeaders().get(JsonKey.X_AUTH_USER_ORG_ID);
        userMap.put(JsonKey.SOURCE_CREATION_TYPE, JsonKey.NGO_BULK_USER_CREATE);
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode requestMapJsonNode = objectMapper.valueToTree(requestMap);
        return handleRequest(
                ssoUserCreateActor,
                ActorOperations.NGO_BULK_CREATE_USER_V5.getValue(),
                requestMapJsonNode,
                req -> {
                    Request request = (Request) req;
                    request.getRequest().put("sync", true);
                    request.getRequest().put(JsonKey.X_AUTH_USER_ORG_ID, authUserOrgId.isPresent() ? authUserOrgId.get() : null);
                    new UserRequestValidator().validateUserCreateV5(request);
                    request.getContext().put(JsonKey.VERSION, JsonKey.VERSION_4);
                    return null;
                },
                null,
                null,
                true,
                httpRequest);
    }

    public CompletionStage<Result> parichayCreateUserV5(Http.Request httpRequest) throws JsonProcessingException {
        return oAuthUserCreateV5(httpRequest, JsonKey.PARICHAY_USER_CREATE);
    }

    public CompletionStage<Result> oilIndiaCreateUserV5(Http.Request httpRequest) throws JsonProcessingException {
        return oAuthUserCreateV5(httpRequest, JsonKey.OILINDIA_USER_CREATE, DataCacheHandler.getConfigSettings().get(JsonKey.OIL_INDIA_ORG_CHANNEL));
    }

    public CompletionStage<Result> ntpcCreateUserV5(Http.Request httpRequest) throws JsonProcessingException {
        return oAuthUserCreateV5(httpRequest, JsonKey.NTPC_USER_CREATE, DataCacheHandler.getConfigSettings().get(JsonKey.NTPC_ORG_CHANNEL));
    }

    public CompletionStage<Result> oAuthUserCreateV5(Http.Request httpRequest, String sourceCreationType) throws JsonProcessingException {
        return oAuthUserCreateV5(httpRequest, sourceCreationType, DataCacheHandler.getConfigSettings().get(JsonKey.CUSTODIAN_ORG_CHANNEL));
    }

    public CompletionStage<Result> oAuthUserCreateV5(Http.Request httpRequest, String sourceCreationType, String channel) throws JsonProcessingException {
        Map<String, Object> requestMap = new ObjectMapper().readValue(
                httpRequest.body().asJson().toString(), Map.class);
        Map<String, Object> userMap = (Map<String, Object>) requestMap.get(JsonKey.REQUEST);
        userMap.put(JsonKey.SOURCE_CREATION_TYPE, sourceCreationType);
        userMap.put(JsonKey.CHANNEL, channel);
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode requestMapJsonNode = objectMapper.valueToTree(requestMap);
        return handleRequest(
                ssoUserCreateActor,
                ActorOperations.OAUTH_CREATE_USER_V5.getValue(),
                requestMapJsonNode,
                req -> {
                    Request request = (Request) req;
                    request.getRequest().put("sync", true);
                    new UserRequestValidator().validateUserCreateV5(request);
                    request.getContext().put(JsonKey.VERSION, JsonKey.VERSION_4);
                    return null;
                },
                null,
                null,
                true,
                httpRequest);
    }


    /**
     * email, phone, org (org id), role, group, externalDesignation and externalId. Internally
     * this reuses the same admin user-creation pipeline (org/role resolution, role-assignment
     * authorization, Cassandra write, ES sync) as /v5/cb/user/create.
     */
    public CompletionStage<Result> createSSOIntegrationUser(Http.Request httpRequest) throws JsonProcessingException {
        Map<String, Object> requestMap = new ObjectMapper().readValue(
                httpRequest.body().asJson().toString(), Map.class);
        Map<String, Object> userMap = (Map<String, Object>) requestMap.get(JsonKey.REQUEST);
        if (userMap.containsKey(JsonKey.ORG)) {
            userMap.put(JsonKey.ORG_ID, userMap.remove(JsonKey.ORG));
        }
        if (userMap.containsKey(JsonKey.ROLE) && !userMap.containsKey(JsonKey.ROLES)) {
            Object roleValue = userMap.remove(JsonKey.ROLE);
            userMap.put(
                    JsonKey.ROLES,
                    roleValue instanceof List ? roleValue : Arrays.asList(String.valueOf(roleValue)));
        }
        userMap.put(JsonKey.SOURCE_CREATION_TYPE, JsonKey.SSO_INTEGRATION_USER_CREATE);
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode requestMapJsonNode = objectMapper.valueToTree(requestMap);
        return handleRequest(
                ssoUserCreateActor,
                ActorOperations.CREATE_SSO_INTEGRATION_USER.getValue(),
                requestMapJsonNode,
                req -> {
                    Request request = (Request) req;
                    request.getRequest().put("sync", true);
                    new UserRequestValidator().validateSSOIntegrationCreateUserRequest(request);
                    request.getContext().put(JsonKey.VERSION, JsonKey.VERSION_4);
                    return null;
                },
                null,
                null,
                true,
                httpRequest);
    }

  public CompletionStage<Result> updateUser(Http.Request httpRequest) {

    return handleRequest(
        userUpdateActor,
        ActorOperations.UPDATE_USER.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          request
              .getContext()
              .put(JsonKey.USER_ID, Common.getFromRequest(httpRequest, Attrs.USER_ID));
          new UserRequestValidator().validateUpdateUserRequest(request);
          request
              .getContext()
              .put(JsonKey.IS_AUTH_REQ, Common.getFromRequest(httpRequest, Attrs.IS_AUTH_REQ));

          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

  public CompletionStage<Result> updateUserV2(Http.Request httpRequest) {

    return handleRequest(
        userUpdateActor,
        ActorOperations.UPDATE_USER_V2.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          request
              .getContext()
              .put(JsonKey.USER_ID, Common.getFromRequest(httpRequest, Attrs.USER_ID));
          new UserRequestValidator().validateUpdateUserRequest(request);
          request
              .getContext()
              .put(JsonKey.IS_AUTH_REQ, Common.getFromRequest(httpRequest, Attrs.IS_AUTH_REQ));

          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

  public CompletionStage<Result> updateUserV3(Http.Request httpRequest) {
    return handleRequest(
        userUpdateActor,
        ActorOperations.UPDATE_USER_V3.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          request
              .getContext()
              .put(JsonKey.USER_ID, Common.getFromRequest(httpRequest, Attrs.USER_ID));
          new UserRequestValidator().validateUpdateUserRequestV3(request);
          request
              .getContext()
              .put(JsonKey.IS_AUTH_REQ, Common.getFromRequest(httpRequest, Attrs.IS_AUTH_REQ));

          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

  public CompletionStage<Result> getUserByIdV3(String userId, Http.Request httpRequest) {
    return handleGetUserProfileV3(
        ActorOperations.GET_USER_PROFILE_V3.getValue(),
        ProjectUtil.getLmsUserId(userId),
        httpRequest);
  }

  // removing deprecating columns
  public CompletionStage<Result> getUserByIdV4(String userId, Http.Request httpRequest) {
    return handleGetUserProfileV3(
        ActorOperations.GET_USER_PROFILE_V4.getValue(),
        ProjectUtil.getLmsUserId(userId),
        httpRequest);
  }

  public CompletionStage<Result> getUserByIdV5(String userId, Http.Request httpRequest) {
    return handleGetUserProfileV3(
        ActorOperations.GET_USER_PROFILE_V5.getValue(),
        ProjectUtil.getLmsUserId(userId),
        httpRequest);
  }

    public CompletionStage<Result> getUserByIdForPublic(Http.Request httpRequest) {
        Optional<String> authUserToken =
                httpRequest.getHeaders().get(JsonKey.X_AUTHENTICATED_USER_TOKEN);
        return handleGetUserProfileV4(
                ActorOperations.GET_USER_PROFILE_V5.getValue(), authUserToken.get(),
                httpRequest);
    }

  public CompletionStage<Result> getUserByLoginId(Http.Request httpRequest) {
    final String requestedFields = httpRequest.getQueryString(JsonKey.FIELDS);

    return handleRequest(
        userProfileReadActor,
        ActorOperations.GET_USER_DETAILS_BY_LOGINID.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          new UserRequestValidator().validateVerifyUser(request);
          request.getContext().put(JsonKey.FIELDS, requestedFields);

          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

  public CompletionStage<Result> getUserByKey(String idType, String id, Http.Request httpRequest) {

    HashMap<String, Object> map = new HashMap<>();
    map.put(JsonKey.KEY, JsonKey.LOGIN_ID.equalsIgnoreCase(idType) ? JsonKey.LOGIN_ID : idType);
    map.put(JsonKey.VALUE, ProjectUtil.getLmsUserId(id));
    return handleRequest(
        userProfileReadActor,
        ActorOperations.GET_USER_BY_KEY.getValue(),
        null,
        req -> {
          Request request = (Request) req;
          request.setRequest(map);
          new UserGetRequestValidator().validateGetUserByKeyRequest(request);
          return null;
        },
        null,
        null,
        false,
        httpRequest);
  }

  public CompletionStage<Result> searchUser(Http.Request httpRequest) {
    final String requestedFields = httpRequest.getQueryString(JsonKey.FIELDS);
    return handleSearchRequest(
        searchHandlerActor,
        ActorOperations.USER_SEARCH.getValue(),
        httpRequest.body().asJson(),
        userSearchRequest -> {
          Request request = (Request) userSearchRequest;
          request.getContext().put(JsonKey.FIELDS, requestedFields);
          new BaseRequestValidator().validateSearchRequest(request);
          return null;
        },
        null,
        null,
        getAllRequestHeaders(httpRequest),
        ProjectUtil.EsType.user.getTypeName(),
        httpRequest);
  }

  // removing the deprecating columns and disabling search with those columns
  public CompletionStage<Result> searchUserV2(Http.Request httpRequest) {
    final String requestedFields = httpRequest.getQueryString(JsonKey.FIELDS);
    return handleSearchRequest(
        searchHandlerActor,
        ActorOperations.USER_SEARCH_V2.getValue(),
        httpRequest.body().asJson(),
        userSearchRequest -> {
          Request request = (Request) userSearchRequest;
          request.getContext().put(JsonKey.FIELDS, requestedFields);
          new BaseRequestValidator().validateSearchRequest(request);
          return null;
        },
        null,
        null,
        getAllRequestHeaders(httpRequest),
        ProjectUtil.EsType.user.getTypeName(),
        httpRequest);
  }

  public CompletionStage<Result> searchUserV3(Http.Request httpRequest) {
    final String requestedFields = httpRequest.getQueryString(JsonKey.FIELDS);
    return handleSearchRequest(
        searchHandlerActor,
        ActorOperations.USER_SEARCH_V3.getValue(),
        httpRequest.body().asJson(),
        userSearchRequest -> {
          Request request = (Request) userSearchRequest;
          request.getContext().put(JsonKey.FIELDS, requestedFields);
          new BaseRequestValidator().validateSearchRequest(request);
          return null;
        },
        null,
        null,
        getAllRequestHeaders(httpRequest),
        ProjectUtil.EsType.user.getTypeName(),
        httpRequest);
  }

    public CompletionStage<Result> autoSearchUser(String key, Http.Request httpRequest) {
        return handleRequest(
                searchHandlerActor,
                ActorOperations.USER_AUTO_SEARCH.getValue(),
                httpRequest.body().asJson(),
                null,
                key,
                JsonKey.KEY,
                getAllRequestHeaders(httpRequest),
                false,
                httpRequest);
    }

  public CompletionStage<Result> userLookup(Http.Request httpRequest) {
    return handleRequest(
        userLookupActor,
        ActorOperations.USER_LOOKUP.getValue(),
        httpRequest.body().asJson(),
        userSearchRequest -> {
          Request request = (Request) userSearchRequest;
          new UserRequestValidator().validateUserLookupRequest(request);
          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

  private CompletionStage<Result> handleGetUserProfileV3(
      String operation, String userId, Http.Request httpRequest) {
    final boolean isPrivate = httpRequest.path().contains(JsonKey.PRIVATE) ? true : false;
    final String requestedFields = httpRequest.getQueryString(JsonKey.FIELDS);
    final String provider = httpRequest.getQueryString(JsonKey.PROVIDER);
    final String idType = httpRequest.getQueryString(JsonKey.ID_TYPE);
    final String withTokens = httpRequest.getQueryString(JsonKey.WITH_TOKENS);
    userId = ProjectUtil.getLmsUserId(userId);
    return handleRequest(
        userProfileReadActor,
        operation,
        null,
        req -> {
          Request request = (Request) req;
          request.getContext().put(JsonKey.FIELDS, requestedFields);
          request.getContext().put(JsonKey.PRIVATE, isPrivate);
          request.getContext().put(JsonKey.WITH_TOKENS, withTokens);
          request.getContext().put(JsonKey.PROVIDER, provider);
          request.getContext().put(JsonKey.ID_TYPE, idType);
          return null;
        },
        userId,
        JsonKey.USER_ID,
        false,
        httpRequest);
  }

  public CompletionStage<Result> isUserValid(String key, String value, Http.Request httpRequest) {
    HashMap<String, Object> map = new HashMap<>();
    map.put(JsonKey.KEY, key);
    map.put(JsonKey.VALUE, value);
    return handleRequest(
        checkUserExistActor,
        ActorOperations.CHECK_USER_EXISTENCE.getValue(),
        null,
        req -> {
          Request request = (Request) req;
          request.setRequest(map);
          new UserGetRequestValidator().validateGetUserByKeyRequest(request);
          return null;
        },
        null,
        null,
        false,
        httpRequest);
  }

  public CompletionStage<Result> getManagedUsers(String luaUuid, Http.Request httpRequest) {
    HashMap<String, Object> map = new HashMap<>();
    map.put(JsonKey.ID, luaUuid);
    String withTokens = httpRequest.getQueryString(JsonKey.WITH_TOKENS);
    map.put(JsonKey.WITH_TOKENS, withTokens);
    map.put(JsonKey.SORTBY, httpRequest.getQueryString(JsonKey.SORTBY)); // createdDate
    map.put(JsonKey.ORDER, httpRequest.getQueryString(JsonKey.ORDER)); // desc
    return handleRequest(
        managedUserActor,
        ActorOperations.GET_MANAGED_USERS.getValue(),
        null,
        req -> {
          Request request = (Request) req;
          request.setRequest(map);
          new UserRequestValidator().validateUserId(luaUuid);
          return null;
        },
        null,
        null,
        false,
        httpRequest);
  }

  public CompletionStage<Result> userExists(
      String searchKey, String searchValue, Http.Request httpRequest) {
    HashMap<String, Object> map = new HashMap<>();
    map.put(JsonKey.KEY, searchKey);
    map.put(JsonKey.VALUE, searchValue);
    return handleRequest(
        checkUserExistActor,
        ActorOperations.CHECK_USER_EXISTENCEV2.getValue(),
        null,
        req -> {
          Request request = (Request) req;
          request.setRequest(map);
          new UserGetRequestValidator()
              .validateGetUserByKeyRequestaWithCaptcha(request, httpRequest);
          return null;
        },
        null,
        null,
        false,
        httpRequest);
  }

  public CompletionStage<Result> updateUserDeclarations(Http.Request httpRequest) {
    return handleRequest(
        userSelfDeclarationManagementActor,
        ActorOperations.UPDATE_USER_DECLARATIONS.getValue(),
        httpRequest.body().asJson(),
        req -> {
          Request request = (Request) req;
          request.getRequest().put("sync", true);
          new UserRequestValidator().validateUserDeclarationRequest(request);
          return null;
        },
        null,
        null,
        true,
        httpRequest);
  }

    public CompletionStage<Result> getUserLoggedInDetails(Http.Request httpRequest) {
        return handleGetUserProfileV3(
                ActorOperations.GET_USER_LOGIN_V1.getValue(),
                null,
                httpRequest);
    }

    public CompletionStage<Result> getUserMobileLoggedInDetails(Http.Request httpRequest) {
        return handleGetUserProfileV3(
                ActorOperations.GET_USER_MOBILE_LOGIN_V1.getValue(),
                null,
                httpRequest);
    }

    public CompletionStage<Result> userPublicSearch(Http.Request httpRequest) {
        final String requestedFields = httpRequest.getQueryString(JsonKey.FIELDS);
        return handleSearchRequest(
                searchHandlerActor,
                ActorOperations.USER_PUBLIC_SEARCH.getValue(),
                httpRequest.body().asJson(),
                userSearchRequest -> {
                    Request request = (Request) userSearchRequest;
                    request.getContext().put(JsonKey.FIELDS, requestedFields);
                    new BaseRequestValidator().validateSearchRequest(request);
                    return null;
                },
                null,
                null,
                getAllRequestHeaders(httpRequest),
                ProjectUtil.EsType.user.getTypeName(),
                httpRequest);
    }

    public CompletionStage<Result> createSupportUserV5(Http.Request httpRequest) throws JsonProcessingException {
        Map<String, Object> requestMap = mapper.readValue(
                httpRequest.body().asJson().toString(), Map.class);
        Map<String, Object> userMap = (Map<String, Object>) requestMap.get(JsonKey.REQUEST);
        userMap.put(JsonKey.SOURCE_CREATION_TYPE, JsonKey.SUPPORT_USER_CREATE);
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode requestMapJsonNode = objectMapper.valueToTree(requestMap);
        return handleRequest(
                ssoUserCreateActor,
                ActorOperations.CREATE_SUPPORT_USER_V5.getValue(),
                requestMapJsonNode,
                req -> {
                    Request request = (Request) req;
                    request.getRequest().put("sync", true);
                    new UserRequestValidator().validateCreateUserRequest(request);
                    request.getContext().put(JsonKey.VERSION, JsonKey.VERSION_4);
                    return null;
                },
                null,
                null,
                true,
                httpRequest);
    }

    private CompletionStage<Result> handleGetUserProfileV4(
            String operation, String authToken, Http.Request httpRequest) {
        final boolean isPrivate = httpRequest.path().contains(JsonKey.PRIVATE) ? true : false;
        final String requestedFields = httpRequest.getQueryString(JsonKey.FIELDS);
        final String provider = httpRequest.getQueryString(JsonKey.PROVIDER);
        final String idType = httpRequest.getQueryString(JsonKey.ID_TYPE);
        final String withTokens = httpRequest.getQueryString(JsonKey.WITH_TOKENS);
        return handleRequest(
                userProfileReadActor,
                operation,
                null,
                req -> {
                    Request request = (Request) req;
                    if(StringUtils.isBlank(authToken)){
                        throw new ProjectCommonException(
                                ResponseCode.unAuthorized,
                                ResponseCode.unAuthorized.getErrorMessage(),
                                ResponseCode.UNAUTHORIZED.getResponseCode());

                    }
                    String userId = AccessTokenValidator.verifyUserToken(authToken,request.getContext());
                    request.getContext().put(JsonKey.FIELDS, requestedFields);
                    request.getContext().put(JsonKey.PRIVATE, isPrivate);
                    request.getContext().put(JsonKey.WITH_TOKENS, withTokens);
                    request.getContext().put(JsonKey.PROVIDER, provider);
                    request.getContext().put(JsonKey.ID_TYPE, idType);
                    request.getRequest().put(JsonKey.IS_NGO, false);
                    request.getRequest().put(JsonKey.USER_ID, userId);
                    return null;
                },
                null,
               null,
                false,
                httpRequest);
    }
}
