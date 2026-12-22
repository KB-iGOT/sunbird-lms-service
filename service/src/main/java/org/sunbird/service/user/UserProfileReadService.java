package org.sunbird.service.user;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.collections.MapUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.sunbird.actor.organisation.validator.OrgTypeValidator;
import org.sunbird.cassandra.CassandraOperation;
import org.sunbird.dao.userkarmacoinwallet.UserKarmaCoinWalletDao;
import org.sunbird.dao.userkarmacoinwallet.impl.UserKarmaCoinWalletDaoImpl;
import org.sunbird.exception.ProjectCommonException;
import org.sunbird.exception.ResponseCode;
import org.sunbird.exception.ResponseMessage;
import org.sunbird.helper.ServiceFactory;
import org.sunbird.kafka.InstructionEventGenerator;
import org.sunbird.kafka.KafkaClient;
import org.sunbird.keys.JsonKey;
import org.sunbird.logging.LoggerUtil;
import org.sunbird.operations.ActorOperations;
import org.sunbird.redis.UserInfoCache;
import org.sunbird.request.Request;
import org.sunbird.request.RequestContext;
import org.sunbird.response.Response;
import org.sunbird.service.location.LocationService;
import org.sunbird.service.location.LocationServiceImpl;
import org.sunbird.service.organisation.OrgService;
import org.sunbird.service.organisation.impl.OrgServiceImpl;
import org.sunbird.service.user.impl.*;
import org.sunbird.util.*;
import org.sunbird.util.user.UserTncUtil;
import org.sunbird.util.user.UserUtil;

import java.sql.Timestamp;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

public class UserProfileReadService {

  private final LoggerUtil logger = new LoggerUtil(UserProfileReadService.class);
  private final UserService userService = UserServiceImpl.getInstance();
  private final OrgService orgService = OrgServiceImpl.getInstance();
  private final UserRoleService userRoleService = UserRoleServiceImpl.getInstance();
  private final UserOrgService userOrgService = UserOrgServiceImpl.getInstance();
  private final LocationService locationService = LocationServiceImpl.getInstance();
  private final UserSelfDeclarationService userSelfDeclarationService =
      UserSelfDeclarationServiceImpl.getInstance();
  private final UserExternalIdentityService userExternalIdentityService =
    UserExternalIdentityServiceImpl.getInstance();
  private final UserKarmaCoinWalletDao userKarmaCoinWalletDao = UserKarmaCoinWalletDaoImpl.getInstance();
  private final ObjectMapper mapper = new ObjectMapper();

  private final CassandraOperation cassandraOperation = ServiceFactory.getInstance();

  public Response getUserProfileData(Request actorMessage) {
    String id = (String) actorMessage.getRequest().get(JsonKey.USER_ID);
    String idType = (String) actorMessage.getContext().get(JsonKey.ID_TYPE);
    String provider = (String) actorMessage.getContext().get(JsonKey.PROVIDER);
    boolean isPrivate = (boolean) actorMessage.getContext().get(JsonKey.PRIVATE);
    String readVersion = actorMessage.getOperation();
    String userId;
    boolean isNgo = (boolean) actorMessage.getRequest().getOrDefault(JsonKey.IS_NGO, false);
    if (!isNgo) {
      // Check whether its normal read by id call or read by externalId call
      validateProviderAndIdType(provider, idType);
    }
    if (StringUtils.isNotBlank(provider)) {
      userId = getUserIdByExternalId(actorMessage, id, idType, provider);
    } else {
      userId = id;
    }
    Map<String, Object> result =
        validateUserIdAndGetUserDetails(userId, actorMessage.getRequestContext());
    appendUserTypeAndLocation(result, actorMessage);
    Map<String, Object> rootOrg =
        orgService.getOrgById(
            (String) result.get(JsonKey.ROOT_ORG_ID), actorMessage.getRequestContext());
    if (MapUtils.isNotEmpty(rootOrg)
        && (readVersion.equalsIgnoreCase(ActorOperations.GET_USER_PROFILE_V4.getValue())
            || readVersion.equalsIgnoreCase(ActorOperations.GET_USER_PROFILE_V5.getValue()))) {
      Util.getOrgDefaultValue().keySet().forEach(rootOrg::remove);
      Util.getUserDefaultValue().keySet().forEach(result::remove);
    } else {
      result.putAll(Util.getUserDefaultValue());
    }

    OrgTypeValidator.getInstance().updateOrganisationTypeFlags(rootOrg);
    result.put(JsonKey.ROOT_ORG, rootOrg);
    Map<String, List<String>> userOrgRoles = null;
    List<Map<String, Object>> userRolesList =
        userRoleService.getUserRoles(userId, actorMessage.getRequestContext());
    if (readVersion.equalsIgnoreCase(ActorOperations.GET_USER_PROFILE_V5.getValue())) {
      result.put(JsonKey.ROLES, userRolesList);
    } else {
      result.remove(JsonKey.ROLES);
      userOrgRoles = getUserOrgRoles(userRolesList);
    }
    result.put(
        JsonKey.ORGANISATIONS,
        decorateUserOrgList(
            fetchUserOrgRows(
                (String) result.get(JsonKey.ID),
                (String) result.get(JsonKey.ROOT_ORG_ID),
                actorMessage.getRequestContext()),
            userOrgRoles));
    String requestedById =
        (String) actorMessage.getContext().getOrDefault(JsonKey.REQUESTED_BY, "");
    String managedForId = (String) actorMessage.getContext().getOrDefault(JsonKey.MANAGED_FOR, "");
    String managedBy = (String) result.get(JsonKey.MANAGED_BY);
    logger.debug(
        actorMessage.getRequestContext(),
        "requested By and requested user id == "
            + requestedById
            + "  "
            + userId
            + " managedForId= "
            + managedForId
            + " managedBy "
            + managedBy);
    if (!isPrivate && StringUtils.isNotEmpty(managedBy) && !managedBy.equals(requestedById)) {
      ProjectCommonException.throwUnauthorizedErrorException();
    }
    getManagedToken(actorMessage, userId, result, managedBy);
    String requestFields = (String) actorMessage.getContext().get(JsonKey.FIELDS);
    if (StringUtils.isNotBlank(userId)
        && (userId.equalsIgnoreCase(requestedById) || userId.equalsIgnoreCase(managedForId))
        && StringUtils.isBlank(requestFields)) {
      // usr_external_identity / user_declarations are empty in some deployments; when the flag is
      // off the default self-read skips both reads and returns the same empty list. Explicit
      // ?fields=externalIds|declarations and ?provider= lookups are NOT gated by this flag.
      result.put(
          JsonKey.EXTERNAL_IDS,
          isUserReadExternalIdsEnabled()
              ? fetchUserExternalIdentity(userId, result, true, actorMessage.getRequestContext())
              : new ArrayList<>());
    }
    if (StringUtils.isNotBlank((String) actorMessage.getContext().get(JsonKey.FIELDS))) {
      addExtraFieldsInUserProfileResponse(result, requestFields, actorMessage.getRequestContext());
    }
    String encEmail = (String) result.get(JsonKey.EMAIL);
    String encPhone = (String) result.get(JsonKey.PHONE);

    UserUtility.decryptUserDataFrmES(result);
    // Its used for Private user read api to display encoded email and encoded phone in api response
    if (isPrivate) {
      result.put((JsonKey.ENC_PHONE), encPhone);
      result.put((JsonKey.ENC_EMAIL), encEmail);
    }
    updateTnc(result);
    if (null != result.get(JsonKey.ALL_TNC_ACCEPTED)) {
      result.put(
          JsonKey.ALL_TNC_ACCEPTED,
          UserTncUtil.convertTncStringToJsonMap(
              (Map<String, String>) result.get(JsonKey.ALL_TNC_ACCEPTED)));
    }
    addFlagValue(result);
    appendMinorFlag(result);
    // For Backward compatibility , In ES we were sending identifier field
    result.put(JsonKey.IDENTIFIER, userId);

    mapUserRoles(result);
    if(result.containsKey(JsonKey.ROLES) && CollectionUtils.isNotEmpty((Collection) result.get(JsonKey.ROLES))){
      List<String> mentoringRoles = new ArrayList<>();
      List<String> roles = new ArrayList<>();
      if (result.get(JsonKey.ROLES) instanceof List) {
        List<?> list = (List<?>) result.get(JsonKey.ROLES);

        if (!list.isEmpty() && list.get(0) instanceof HashMap) {
          for (Object element : list) {
            HashMap<?, ?> hashmap = (HashMap<?, ?>) element;
            if (hashmap.containsKey(JsonKey.ROLE) && hashmap.get(JsonKey.ROLE) instanceof String) {
              roles.add((String) hashmap.get(JsonKey.ROLE));
            }
          }
        } else if (!list.isEmpty() && list.get(0) instanceof String) {
          for (Object element : list) {
            roles.add((String) element);
          }
        }
      }
      List<String> mentorRoles = List.of(ProjectUtil.getConfigValue(JsonKey.MENTORING_ROLES).split(","));
      for (String element : roles) {
        if (mentorRoles.contains(element)) {
          mentoringRoles.add(element);
        }
      }
      if (!mentoringRoles.isEmpty()){
        Map<String, Object> mentorObj = new HashMap<>();
        mentorObj.put(JsonKey.ROLES,mentoringRoles);
        result.put(JsonKey.MENTORING,mentorObj);
      }
    }


    calculateProfileCompletionPercentage(result,
            userId, actorMessage.getRequestContext());
    addWalletBalance(result, userId, actorMessage.getRequestContext());
    Response response = new Response();
    response.put(JsonKey.RESPONSE, result);
    return response;
  }

  private void addWalletBalance(Map<String, Object> result, String userId, RequestContext context) {
    Map<String, Object> wallet = userKarmaCoinWalletDao.getWallet(userId, context);
    int totalEarned = wallet == null ? 0 : ((Number) wallet.getOrDefault(JsonKey.TOTAL_EARNED, 0)).intValue();
    int totalRedeemed = wallet == null ? 0 : ((Number) wallet.getOrDefault(JsonKey.TOTAL_REDEEMED, 0)).intValue();
    result.put(JsonKey.WALLET_BALANCE, totalEarned - totalRedeemed);
  }

  /**
   * Recursively traverses a JSON structure represented by a JsonNode and generates a list of
   * JSON paths to non-null values.
   *
   * @param currentPath The current JSON path being processed. Initially an empty string.
   * @param jsonNode    The JsonNode representing the current JSON structure.
   * @return A List<String> containing paths to non-null values in the JSON structure.
   */
  private static List<String> fetchNonNullJsonPaths(String currentPath, JsonNode jsonNode) {
    List<String> nonNullPaths = new ArrayList<>();
    if (jsonNode.isObject()) {
      jsonNode.fields().forEachRemaining(entry -> {
        String key = entry.getKey();
        JsonNode value = entry.getValue();
        String newPath = currentPath.isEmpty() ? key : currentPath + "." + key;
        if ((value.isTextual() && !value.isNull() && !value.textValue().isEmpty()) || value.isNumber() || value.isBoolean()) {
          nonNullPaths.add(newPath);
        }
        // Recursively call the method for the nested value.
        nonNullPaths.addAll(fetchNonNullJsonPaths(newPath, value));
      });
    } else if (jsonNode.isArray()) {
      for (int i = 0; i < jsonNode.size(); i++) {
        String newPath = currentPath + "[" + i + "]";
        JsonNode value = jsonNode.get(i);
        if ((value.isTextual() && !value.isNull() && !value.textValue().isEmpty())  || value.isNumber() || value.isBoolean()) {
          nonNullPaths.add(newPath);
        }
        // Recursively call the method for the nested value.
        nonNullPaths.addAll(fetchNonNullJsonPaths(newPath, value));
      }
    }
    return nonNullPaths;
  }

  private Map<String, List<String>> getUserOrgRoles(List<Map<String, Object>> userRolesList) {
    Map<String, List<String>> userOrgRoles = new HashMap<>();
    for (Map userRole : userRolesList) {
      List<Map<String, String>> scopeMap = (List<Map<String, String>>) userRole.get(JsonKey.SCOPE);
      if (CollectionUtils.isNotEmpty(scopeMap)) {
        for (Map scope : scopeMap) {
          String orgId = (String) scope.get(JsonKey.ORGANISATION_ID);
          String role = (String) userRole.get(JsonKey.ROLE);
          if (userOrgRoles.containsKey(orgId)) {
            List<String> roles = userOrgRoles.get(orgId);
            roles.add(role);
            userOrgRoles.put(orgId, roles);
          } else {
            userOrgRoles.put(orgId, new ArrayList(Arrays.asList(role)));
          }
        }
      }
    }
    return userOrgRoles;
  }

  public void appendUserTypeAndLocation(Map<String, Object> result, Request actorMessage) {
    List<Map<String, Object>> userTypeDetailsList = new ArrayList<>();
    try {
      if (StringUtils.isNotEmpty((String) result.get(JsonKey.PROFILE_USERTYPES))) {
        userTypeDetailsList =
            mapper.readValue(
                (String) result.get(JsonKey.PROFILE_USERTYPES), new TypeReference<>() {});
      }
    } catch (Exception e) {
      logger.error(
          actorMessage.getRequestContext(),
          "Exception because of mapper read value" + result.get(JsonKey.PROFILE_USERTYPES),
          e);
    }
    Map<String, Object> userTypeDetails = new HashMap<>();
    try {
      if (StringUtils.isNotEmpty((String) result.get(JsonKey.PROFILE_USERTYPE))) {
        userTypeDetails =
            mapper.readValue(
                (String) result.get(JsonKey.PROFILE_USERTYPE), new TypeReference<>() {});
      }
    } catch (Exception e) {
      logger.error(
          actorMessage.getRequestContext(),
          "Exception because of mapper read value" + result.get(JsonKey.PROFILE_USERTYPE),
          e);
    }

    List<Map<String, String>> userLocList = new ArrayList<>();
    List<String> locationIds = new ArrayList<>();
    try {
      if (StringUtils.isNotEmpty((String) result.get(JsonKey.PROFILE_LOCATION))) {
        userLocList =
            mapper.readValue(
                (String) result.get(JsonKey.PROFILE_LOCATION), new TypeReference<>() {});
        if (CollectionUtils.isNotEmpty(userLocList)) {
          locationIds =
              userLocList.stream().map(m -> m.get(JsonKey.ID)).collect(Collectors.toList());
        }
      }
    } catch (Exception ex) {
      logger.error(
          actorMessage.getRequestContext(),
          "Exception occurred while mapping " + result.get(JsonKey.PROFILE_LOCATION),
          ex);
    }
    if (actorMessage
        .getOperation()
        .equalsIgnoreCase(ActorOperations.GET_USER_PROFILE_V3.getValue())) {
      if (MapUtils.isNotEmpty(userTypeDetails)) {
        result.put(JsonKey.USER_TYPE, userTypeDetails.get(JsonKey.TYPE));
        result.put(JsonKey.USER_SUB_TYPE, userTypeDetails.get(JsonKey.SUB_TYPE));
      } else {
        result.put(JsonKey.USER_TYPE, null);
        result.put(JsonKey.USER_SUB_TYPE, null);
      }
      result.put(JsonKey.LOCATION_IDS, locationIds);
    } else {
      result.remove(JsonKey.USER_TYPE);
      result.remove(JsonKey.USER_SUB_TYPE);
      result.remove(JsonKey.LOCATION_IDS);
    }
    result.put(JsonKey.PROFILE_USERTYPE, userTypeDetails);
    result.put(JsonKey.PROFILE_USERTYPES, userTypeDetailsList);
    result.put(JsonKey.PROFILE_LOCATION, userLocList);
  }

  private void appendMinorFlag(Map<String, Object> result) {
    String dob = (String) result.get(JsonKey.DOB);
    if (StringUtils.isNotEmpty(dob)) {
      int year = Integer.parseInt(dob.split("-")[0]);
      LocalDate currentDate = LocalDate.now();
      int currentYear = currentDate.getYear();
      // reason for keeping 19 instead of 18 is, all dob's will be saving with 12-31 appending to
      // the year so 18 will be completed in the jan 1st
      // for eg: 2004-12-31 will become major after 2023 jan 1st.
      boolean isMinor = currentYear - year <= 19;
      result.put(JsonKey.IS_MINOR, isMinor);
    }
  }

  private void addFlagValue(Map<String, Object> userDetails) {
    int flagsValue = Integer.parseInt(userDetails.get(JsonKey.FLAGS_VALUE).toString());
    Map<String, Boolean> userFlagMap = UserFlagUtil.assignUserFlagValues(flagsValue);
    userDetails.putAll(userFlagMap);
  }

  private Map<String, Object> getManagedToken(
      Request actorMessage, String userId, Map<String, Object> result, String managedBy) {
    boolean withTokens =
        Boolean.parseBoolean((String) actorMessage.getContext().get(JsonKey.WITH_TOKENS));

    if (withTokens && StringUtils.isNotEmpty(managedBy)) {
      String managedToken = (String) actorMessage.getContext().get(JsonKey.MANAGED_TOKEN);
      if (StringUtils.isEmpty(managedToken)) {
        logger.debug(
            actorMessage.getRequestContext(),
            "UserProfileReadService: getUserProfileData: calling token generation for: " + userId);
        List<Map<String, Object>> userList = new ArrayList<>();
        userList.add(result);
        // Fetch encrypted token from admin utils
        Map<String, Object> encryptedTokenList =
            userService.fetchEncryptedToken(managedBy, userList, actorMessage.getRequestContext());
        // encrypted token for each managedUser in respList
        userService.appendEncryptedToken(
            encryptedTokenList, userList, actorMessage.getRequestContext());
        result = userList.get(0);
      } else {
        result.put(JsonKey.MANAGED_TOKEN, managedToken);
      }
    }
    return result;
  }

  /** Read side of the organisations[] build: the user_organisation rows, nothing else. */
  private List<Map<String, Object>> fetchUserOrgRows(
      String userId, String rootOrgId, RequestContext requestContext) {
    // A user belongs to exactly one organisation (user.rootOrgId), so first read just that mapping
    // row by its full key (cacheable, no partition scan). The top-level "roles" of the response is
    // derived from organisations[*].roles, so if that row is missing or carries a different
    // organisationId than rootOrgId (legacy data, incomplete migration) we MUST fall back to the
    // partition read the API always did, otherwise roles disappear and every role-checked API
    // downstream (uiproxy) returns 403.
    List<Map<String, Object>> userOrgList = null;
    if (StringUtils.isNotBlank(rootOrgId)) {
      userOrgList = userOrgService.getUserOrgDetails(userId, rootOrgId, requestContext);
      if (CollectionUtils.isEmpty(userOrgList)) {
        logger.info(
            requestContext,
            "fetchUserOrgList: no user_organisation row for userId " + userId + " and rootOrgId "
                + rootOrgId + ", falling back to full mapping read");
        userOrgList = null;
      }
    }
    if (userOrgList == null) {
      userOrgList = userOrgService.getUserOrgListByUserId(userId, requestContext);
    }
    if (userOrgList == null) {
      userOrgList = new ArrayList<>();
    }
    return userOrgList;
  }

  /** Post-processing side of the organisations[] build: drop deleted rows, flags, roles merge. */
  private List<Map<String, Object>> decorateUserOrgList(
      List<Map<String, Object>> userOrgList, Map<String, List<String>> userOrgRoles) {
    List<Map<String, Object>> usrOrgList = new ArrayList<>();
    for (Map<String, Object> userOrg : userOrgList) {
      Boolean isDeleted = (Boolean) userOrg.get(JsonKey.IS_DELETED);
      if (null == isDeleted || (!isDeleted.booleanValue())) {
        updateAssociationMechanism(userOrg);
        userOrg.remove(JsonKey.ROLES);
        String organisationId = (String) userOrg.get(JsonKey.ORGANISATION_ID);
        if (MapUtils.isNotEmpty(userOrgRoles) && userOrgRoles.containsKey(organisationId)) {
          userOrg.put(JsonKey.ROLES, userOrgRoles.get(organisationId));
        }
        usrOrgList.add(userOrg);
      }
    }
    return usrOrgList;
  }

  private void updateAssociationMechanism(Map<String, Object> userOrg) {
    AssociationMechanism associationMechanism = new AssociationMechanism();
    if (null != userOrg.get(JsonKey.ASSOCIATION_TYPE)) {
      int associationType = (int) userOrg.get(JsonKey.ASSOCIATION_TYPE);
      associationMechanism.setAssociationType(associationType);
      userOrg.put(JsonKey.IS_SSO, associationMechanism.isAssociationType(AssociationMechanism.SSO));
      userOrg.put(
          JsonKey.IS_SELF_DECLARATION,
          associationMechanism.isAssociationType(AssociationMechanism.SELF_DECLARATION));
      userOrg.put(
          JsonKey.IS_SYSTEM_UPLOAD,
          associationMechanism.isAssociationType(AssociationMechanism.SYSTEM_UPLOAD));
    }
  }

  private Map<String, Object> validateUserIdAndGetUserDetails(
      String userId, RequestContext context) {
    Map<String, Object> user = userService.getUserDetailsById(userId, context);
    // check whether user active or not
    Boolean isDeleted = (Boolean) user.get(JsonKey.IS_DELETED);
    if (null != isDeleted && isDeleted) {
      ProjectCommonException.throwClientErrorException(ResponseCode.userAccountlocked);
    }
    removeUserPrivateField(user);
    return user;
  }

  private String getUserIdByExternalId(
      Request actorMessage, String id, String idType, String provider) {
    String userId =
        userExternalIdentityService.getUserV1(
            id, provider, idType, actorMessage.getRequestContext());
    if (StringUtils.isBlank(userId)) {
      throw new ProjectCommonException(
          ResponseCode.resourceNotFound,
          ProjectUtil.formatMessage(
              ResponseMessage.Message.EXTERNALID_NOT_FOUND, id, idType, provider),
          ResponseCode.RESOURCE_NOT_FOUND.getResponseCode());
    }
    return userId;
  }

  private void validateProviderAndIdType(String provider, String idType) {
    if (StringUtils.isNotBlank(provider) && StringUtils.isBlank(idType)) {
      ProjectCommonException.throwClientErrorException(
          ResponseCode.mandatoryParamsMissing,
          MessageFormat.format(
              ResponseCode.mandatoryParamsMissing.getErrorMessage(), JsonKey.ID_TYPE));
    }
  }

  private void removeUserPrivateField(Map<String, Object> responseMap) {
    for (int i = 0; i < ProjectUtil.excludes.length; i++) {
      responseMap.remove(ProjectUtil.excludes[i]);
    }
    responseMap.remove(JsonKey.ADDRESS);
  }

  public void updateTnc(Map<String, Object> userMap) {
    Map<String, Object> tncConfigMap = null;
    try {
      String tncValue = DataCacheHandler.getConfigSettings().get(JsonKey.TNC_CONFIG);
      tncConfigMap = mapper.readValue(tncValue, Map.class);

    } catch (Exception e) {
      logger.error(
          "UserProfileReadService:updateTncInfo: Exception occurred while getting system setting for"
              + JsonKey.TNC_CONFIG
              + e.getMessage(),
          e);
    }

    if (MapUtils.isNotEmpty(tncConfigMap)) {
      try {
        String tncLatestVersion = (String) tncConfigMap.get(JsonKey.LATEST_VERSION);
        userMap.put(JsonKey.TNC_LATEST_VERSION, tncLatestVersion);
        String tncUserAcceptedVersion = (String) userMap.get(JsonKey.TNC_ACCEPTED_VERSION);
        Object tncUserAcceptedOn = userMap.get(JsonKey.TNC_ACCEPTED_ON);
        userMap.put(JsonKey.PROMPT_TNC, false);
        String url = (String) ((Map) tncConfigMap.get(tncLatestVersion)).get(JsonKey.URL);
        logger.debug("UserProfileReadService:updateTncInfo: url = " + url);
        userMap.put(JsonKey.TNC_LATEST_VERSION_URL, url);
        if ((StringUtils.isEmpty(tncUserAcceptedVersion)
                || !tncUserAcceptedVersion.equalsIgnoreCase(tncLatestVersion)
                || (null == tncUserAcceptedOn))
            && (tncConfigMap.containsKey(tncLatestVersion))) {
          userMap.put(JsonKey.PROMPT_TNC, true);
        }
      } catch (Exception e) {
        logger.error(
            "UserProfileReadService:updateTncInfo: Exception occurred with error message = "
                + e.getMessage(),
            e);
      }
    }
  }

  private boolean isUserReadExternalIdsEnabled() {
    String value = ProjectUtil.getConfigValue(JsonKey.USER_READ_EXTERNAL_IDS_ENABLED);
    return StringUtils.isBlank(value) || Boolean.parseBoolean(value.trim());
  }

  public List<Map<String, String>> fetchUserExternalIdentity(
      String userId, Map<String, Object> user, boolean mergeDeclarations, RequestContext context) {
    try {
      List<Map<String, String>> dbResExternalIds =
          userExternalIdentityService.getExternalIds(userId, mergeDeclarations, context);
      // update orgId to provider in externalIds
      String rootOrgId = (String) user.get(JsonKey.ROOT_ORG_ID);
      String provider = (String) user.get(JsonKey.CHANNEL);
      updateExternalIdsOrgIdWithProvider(dbResExternalIds, rootOrgId, provider, context);
      return dbResExternalIds;
    } catch (Exception ex) {
      logger.error(
          context, "Exception occurred while fetching user externalId. " + ex.getMessage(), ex);
    }
    return new ArrayList<>();
  }

  private void updateExternalIdsOrgIdWithProvider(
      List<Map<String, String>> dbResExternalIds,
      String rootOrgId,
      String provider,
      RequestContext context) {
    if (CollectionUtils.isNotEmpty(dbResExternalIds)
        && StringUtils.isNotBlank(rootOrgId)
        && StringUtils.isNotBlank(dbResExternalIds.get(0).get(JsonKey.PROVIDER))
        && ((dbResExternalIds.get(0).get(JsonKey.PROVIDER)).equalsIgnoreCase(rootOrgId))) {
      dbResExternalIds.forEach(
          s -> {
            if (s.get(JsonKey.PROVIDER) != null
                && s.get(JsonKey.PROVIDER).equals(s.get(JsonKey.ID_TYPE))) {
              s.put(JsonKey.ID_TYPE, provider);
            }
            s.put(JsonKey.PROVIDER, provider);
          });

    } else {
      UserUtil.updateExternalIdsWithProvider(dbResExternalIds, context);
    }
  }

  public void addExtraFieldsInUserProfileResponse(
      Map<String, Object> result, String fields, RequestContext context) {
    if (!StringUtils.isBlank(fields)) {
      result.put(JsonKey.LAST_LOGIN_TIME, Long.parseLong("0"));
      if (fields.contains(JsonKey.TOPIC)) {
        result.put(JsonKey.TOPICS, new HashSet<>());
      }
      if (fields.contains(JsonKey.ROLES)) {
        result.put(JsonKey.ROLE_LIST, DataCacheHandler.getUserReadRoleList());
      }
      if (fields.contains(JsonKey.ORGANISATIONS)) {
        updateUserOrgInfo((List) result.get(JsonKey.ORGANISATIONS), context);
      }
      if (fields.contains(JsonKey.LOCATIONS)) {
        List<Map<String, String>> userLocList =
            (List<Map<String, String>>) result.get(JsonKey.PROFILE_LOCATION);
        if (CollectionUtils.isNotEmpty(userLocList)) {
          List<String> locationIds =
              userLocList.stream().map(m -> m.get(JsonKey.ID)).collect(Collectors.toList());
          List<Map<String, Object>> userLocations = getUserLocations(locationIds, context);
          if (CollectionUtils.isNotEmpty(userLocations)) {
            result.put(JsonKey.USER_LOCATIONS, userLocations);
            // For adding school, request need to have fields=locations,organisations, as externalid
            // id is populated with this request only
            if (fields.contains(JsonKey.ORGANISATIONS)) {
              try {
                addSchoolLocation(result, context);
              } catch (Exception e) {
                logger.error("Not able to fetch school details in user read - user location", e);
              }
            }
            result.remove(JsonKey.LOCATION_IDS);
            result.remove(JsonKey.PROFILE_LOCATION);
          }
        }
      }
      if (fields.contains(JsonKey.DECLARATIONS)) {
        List<Map<String, Object>> declarations =
            userSelfDeclarationService.fetchUserDeclarations(
                (String) result.get(JsonKey.ID), context);
        result.put(JsonKey.DECLARATIONS, declarations);
      }
      if (CollectionUtils.isEmpty((List<Map<String, String>>) result.get(JsonKey.EXTERNAL_IDS))
          && fields.contains(JsonKey.EXTERNAL_IDS)) {
        List<Map<String, String>> resExternalIds =
            fetchUserExternalIdentity((String) result.get(JsonKey.ID), result, false, context);
        result.put(JsonKey.EXTERNAL_IDS, resExternalIds);
      }
    }
  }

  private void addSchoolLocation(Map<String, Object> result, RequestContext context) {
    String rootOrgId = (String) result.get(JsonKey.ROOT_ORG_ID);
    List<Map<String, Object>> organisations =
        (List<Map<String, Object>>) result.get(JsonKey.ORGANISATIONS);
    List<Map<String, Object>> userLocation =
        (List<Map<String, Object>>) result.get(JsonKey.USER_LOCATIONS);
    // inorder to add school, user should have sub-org and attached to locations hierarchy as parent
    // block/cluster
    if (CollectionUtils.isNotEmpty(organisations)
        && organisations.size() > 1
        && userLocation.size() >= 3) {
      for (int i = 0; i < organisations.size(); i++) {
        String organisationId = (String) organisations.get(i).get(JsonKey.ORGANISATION_ID);
        if (StringUtils.isNotBlank(organisationId) && !organisationId.equalsIgnoreCase(rootOrgId)) {
          if (StringUtils.isNotBlank((String) organisations.get(i).get(JsonKey.ORG_NAME))
              && StringUtils.isNotBlank((String) organisations.get(i).get(JsonKey.EXTERNAL_ID))) {
            Map<String, Object> schoolLocation = new HashMap<>();
            schoolLocation.put(JsonKey.NAME, organisations.get(i).get(JsonKey.ORG_NAME));
            schoolLocation.put(JsonKey.TYPE, JsonKey.LOCATION_TYPE_SCHOOL);
            schoolLocation.put(JsonKey.CODE, organisations.get(i).get(JsonKey.EXTERNAL_ID));
            schoolLocation.put(JsonKey.ID, organisationId);
            schoolLocation.put(JsonKey.PARENT_ID, "");
            userLocation.add(schoolLocation);
          } else {
            logger.info(context, "School details are blank for orgId = " + organisationId);
          }
        }
      }
    }
  }

  private List<Map<String, Object>> getUserLocations(
      List<String> locationIds, RequestContext context) {
    if (CollectionUtils.isNotEmpty(locationIds)) {
      List<String> locationFields =
          Arrays.asList(JsonKey.CODE, JsonKey.NAME, JsonKey.TYPE, JsonKey.PARENT_ID, JsonKey.ID);
      return locationService.getLocationsByIds(locationIds, locationFields, context);
    }
    return new ArrayList<>();
  }

  private void updateUserOrgInfo(List<Map<String, Object>> userOrgs, RequestContext context) {
    Map<String, Map<String, Object>> orgInfoMap = fetchAllOrgById(userOrgs, context);
    Map<String, Map<String, Object>> locationInfoMap = fetchAllLocationsById(orgInfoMap, context);
    prepUserOrgInfoWithAdditionalData(userOrgs, orgInfoMap, locationInfoMap);
  }

  private Map<String, Map<String, Object>> fetchAllOrgById(
      List<Map<String, Object>> userOrgs, RequestContext context) {
    List<String> orgIds =
        userOrgs
            .stream()
            .map(m -> (String) m.get(JsonKey.ORGANISATION_ID))
            .distinct()
            .collect(Collectors.toList());
    if (CollectionUtils.isNotEmpty(orgIds)) {
      List<String> fields =
          Arrays.asList(
              JsonKey.ORG_NAME,
              JsonKey.CHANNEL,
              JsonKey.HASHTAGID,
              JsonKey.ORG_LOCATION,
              JsonKey.LOCATION_IDS,
              JsonKey.ID,
              JsonKey.EXTERNAL_ID,
              JsonKey.ORGANISATION_TYPE);
      List<Map<String, Object>> userOrgResponseList =
          orgService.getOrgByIds(orgIds, fields, context);
      if (CollectionUtils.isNotEmpty(userOrgResponseList)) {
        return userOrgResponseList
            .stream()
            .collect(Collectors.toMap(obj -> (String) obj.get("id"), val -> val));
      }
    }
    return new HashMap<>();
  }

  private Map<String, Map<String, Object>> fetchAllLocationsById(
      Map<String, Map<String, Object>> orgInfoMap, RequestContext context) {
    Set<String> locationSet = new HashSet<>();
    for (Map<String, Object> org : orgInfoMap.values()) {
      List<String> locationIds = null;
      List<Map<String, String>> orgLocList = (List) org.get(JsonKey.ORG_LOCATION);
      if (CollectionUtils.isNotEmpty(orgLocList)) {
        locationIds = orgLocList.stream().map(m -> m.get(JsonKey.ID)).collect(Collectors.toList());
        org.put(JsonKey.ORG_LOCATION, orgLocList);
      } else {
        org.put(JsonKey.ORG_LOCATION, new ArrayList<>());
      }
      if (CollectionUtils.isNotEmpty(locationIds)) {
        locationIds.forEach(
            locId -> {
              if (StringUtils.isNotBlank(locId)) {
                locationSet.add(locId);
              }
            });
      }
      org.put(JsonKey.LOCATION_IDS, locationIds);
    }
    if (CollectionUtils.isNotEmpty(locationSet)) {
      List<String> locList = new ArrayList<>(locationSet);
      List<Map<String, Object>> locationResponseList =
          locationService.getLocationsByIds(locList, null, context);
      return locationResponseList
          .stream()
          .collect(Collectors.toMap(obj -> (String) obj.get("id"), val -> val));
    } else {
      return new HashMap<>();
    }
  }

  private void prepUserOrgInfoWithAdditionalData(
      List<Map<String, Object>> userOrgs,
      Map<String, Map<String, Object>> orgInfoMap,
      Map<String, Map<String, Object>> locationInfoMap) {
    for (Map<String, Object> usrOrg : userOrgs) {
      Map<String, Object> orgInfo = orgInfoMap.get(usrOrg.get(JsonKey.ORGANISATION_ID));
      if (MapUtils.isNotEmpty(orgInfo)) {
        usrOrg.put(JsonKey.ORG_NAME, orgInfo.get(JsonKey.ORG_NAME));
        usrOrg.put(JsonKey.CHANNEL, orgInfo.get(JsonKey.CHANNEL));
        usrOrg.put(JsonKey.HASHTAGID, orgInfo.get(JsonKey.HASHTAGID));
        usrOrg.put(JsonKey.LOCATION_IDS, orgInfo.get(JsonKey.LOCATION_IDS));
        usrOrg.put(JsonKey.ORG_LOCATION, orgInfo.get(JsonKey.ORG_LOCATION));
        usrOrg.put(JsonKey.EXTERNAL_ID, orgInfo.get(JsonKey.EXTERNAL_ID));
        if (null != orgInfo.get(JsonKey.ORGANISATION_TYPE)) {
          int orgType = (int) orgInfo.get(JsonKey.ORGANISATION_TYPE);
          boolean isSchool =
              (orgType == OrgTypeValidator.getInstance().getValueByType(JsonKey.ORG_TYPE_SCHOOL)) ? true : false;
          usrOrg.put(JsonKey.IS_SCHOOL, isSchool);
        }
        if (MapUtils.isNotEmpty(locationInfoMap)) {
          usrOrg.put(
              JsonKey.LOCATIONS,
              prepLocationFields(
                  (List<String>) orgInfo.get(JsonKey.LOCATION_IDS), locationInfoMap));
        }
      }
    }
  }

  private List<Map<String, Object>> prepLocationFields(
      List<String> locationIds, Map<String, Map<String, Object>> locationInfoMap) {
    List<Map<String, Object>> retList = new ArrayList<>();
    if (locationIds != null) {
      for (String locationId : locationIds) {
        retList.add(locationInfoMap.get(locationId));
      }
    }
    return retList;
  }

  private void mapUserRoles(Map<String, Object> result) {
    List<Map<String, Object>> organisations = (List<Map<String, Object>>) result.get(JsonKey.ORGANISATIONS);
    List<String> roleList = new ArrayList<String>();
    for(Map<String, Object> org : organisations) {
      boolean isDeleted = (boolean) org.get(JsonKey.IS_DELETED);
      if (!isDeleted && org.get(JsonKey.ROLES) != null) {
        roleList.addAll((List<String>)org.get(JsonKey.ROLES));
      }
    }
    if(CollectionUtils.isNotEmpty(roleList)) {
      result.put(JsonKey.ROLES, roleList);
    }
  }

    public Response getUserLoggedInDetails(Request actorMessage) throws Exception {
        String userId = (String) actorMessage.getContext().get("requestedBy");
        Map<String, Object> map1 = new HashMap<>();
        map1.putIfAbsent(JsonKey.ID, userId);
        Response response = cassandraOperation.getRecordsByProperties(JsonKey.SUNBIRD, JsonKey.USER, map1, actorMessage.getRequestContext());
        Map<String, Object> userDetailsMap = new HashMap<>();
        List<Map<String, Object>> list = (List<Map<String, Object>>) response.get(JsonKey.RESPONSE);
        list.forEach(a -> a.forEach(userDetailsMap::putIfAbsent));
        list.forEach(map ->
                map.forEach((key, value) ->
                        userDetailsMap.putIfAbsent(key.toLowerCase(), value)
                )
        );
      // Since 4.8.36 login times live in sunbird.user_logins; user.first_login only holds the
      // value for users who logged in before that. The old check looked at user.first_login only,
      // so every later login was treated as a first login (first_login overwritten, Kafka event
      // sent every time, with a null userId).
      Object firstLogin = getWebFirstLogin(userId, actorMessage.getRequestContext());
      if (firstLogin == null) {
        firstLogin = userDetailsMap.get(JsonKey.FIRST_LOGIN);
      }
      Timestamp now = new Timestamp(System.currentTimeMillis());
      Map<String, Object> map = new HashMap<>();
      map.put(JsonKey.CONSENT_USER_ID, userId);
      map.put(JsonKey.LAST_LOGIN, now);
      if (firstLogin == null) {
        map.put(JsonKey.FIRST_LOGIN, now);
        cassandraOperation.upsertRecord(JsonKey.SUNBIRD, JsonKey.USER_LOGIN, map, actorMessage.getRequestContext());
        UserInfoCache.evictFields(userId, UserInfoCache.FIELD_LOGIN);
        String onboardUserOnFirstLogin = ProjectUtil.getConfigValue("kafka_topic_name_user_profile_update");
        Map<String, String> userUpdateMap = new HashMap<>();
        userUpdateMap.put(JsonKey.USER_ID, userId);
        InstructionEventGenerator.userUpdateEvent("", onboardUserOnFirstLogin, userUpdateMap);
      } else {
        // Keeps the real first login date; also copies a pre-4.8.36 user.first_login into
        // user_logins, where every reader now looks for it.
        map.put(JsonKey.FIRST_LOGIN, firstLogin);
        cassandraOperation.upsertRecord(JsonKey.SUNBIRD, JsonKey.USER_LOGIN, map, actorMessage.getRequestContext());
        UserInfoCache.evictFields(userId, UserInfoCache.FIELD_LOGIN);
      }
        response.put(JsonKey.FIRST_LOGIN,map.get(JsonKey.FIRST_LOGIN));
        response.put(JsonKey.LAST_LOGIN,map.get(JsonKey.LAST_LOGIN));
        response.put(JsonKey.CONSENT_USER_ID,userId);
        response.put(JsonKey.SELF_REGISTRATION,userDetailsMap.get(JsonKey.CREATEDBY) == null);
        return response;
    }


  /** first_login of the web login from sunbird.user_logins, or null if the user has none. */
  private Object getWebFirstLogin(String userId, RequestContext context) {
    Response loginResponse =
        cassandraOperation.getRecordsByProperty(
            JsonKey.SUNBIRD, JsonKey.USER_LOGIN, JsonKey.CONSENT_USER_ID,
            Collections.singletonList(userId), context);
    List<Map<String, Object>> loginList =
        (List<Map<String, Object>>) loginResponse.get(JsonKey.RESPONSE);
    return CollectionUtils.isNotEmpty(loginList) ? loginList.get(0).get(JsonKey.FIRST_LOGIN) : null;
  }

  protected void calculateProfileCompletionPercentage(Map<String, Object> profileData,
                                                        String userId, RequestContext requestContext) {

    if (MapUtils.isEmpty(profileData)) {
      profileData.put(JsonKey.PROFILE_COMPLETION_PERCENTAGE, 0.0);
      profileData.put(JsonKey.PROFILE_UPDATE_COMPLETION, 0);
      return;
    }
    List<Map<String, Object>> userOrgList = (List<Map<String, Object>>) profileData.get(JsonKey.ORGANISATIONS);
    Map<String, Object> organisation = CollectionUtils.isNotEmpty(userOrgList)
            ? userOrgList.get(0)
            : Collections.emptyMap();
    List<String> roles = (List<String>) organisation.getOrDefault(JsonKey.ROLES, Collections.emptyList());
    boolean isVolunteer = CollectionUtils.isNotEmpty(roles) && roles.contains(JsonKey.VOLUNTEER);

    List<String> requiredFields = List.of(
            ProjectUtil.getConfigValue(
                            isVolunteer
                                    ? JsonKey.NGO_PROFILE_COMPLETION_REQUIRED_FIELDS
                                    : JsonKey.PROFILE_COMPLETION_REQUIRED_FIELDS)
                    .split(","));

    List<String> requiredExtendedUserFields = List.of(
            ProjectUtil.getConfigValue(
                            isVolunteer
                                    ? JsonKey.NGO_USER_EXTENDED_PROFILE_READ_FIELDS
                                    : JsonKey.USER_EXTENDED_PROFILE_READ_FIELDS)
                    .split(","));

    double fieldWeightage = Double.parseDouble(
            ProjectUtil.getConfigValue(
                    isVolunteer
                            ? JsonKey.NGO_PROFILE_COMPLETION_FIELD_WEIGHT
                            : JsonKey.PROFILE_COMPLETION_FIELD_WEIGHT));


    if (requiredFields.isEmpty()) {
      profileData.put(JsonKey.PROFILE_COMPLETION_PERCENTAGE, 0.0);
      profileData.put(JsonKey.PROFILE_UPDATE_COMPLETION, 0);
      return;
    }
    double totalCompletion = 0.0;
    Map<String, Object> nestedData = Optional.ofNullable(profileData.get(JsonKey.PROFILE_DETAILS))
            .filter(Map.class::isInstance)
            .map(Map.class::cast)
            .orElse(Collections.emptyMap());
    // One read of the user's user_extended_profile contextTypes (cached) replaces one Cassandra
    // query per extended field; "filled" still means "a row exists for that contextType".
    Set<String> extendedContextTypes = null;
    for (String field : requiredFields) {
      boolean isFilled;
      try {
        if (requiredExtendedUserFields.contains(field)) {
          if (extendedContextTypes == null) {
            extendedContextTypes = fetchExtendedProfileContextTypes(userId, requestContext);
          }
          isFilled = extendedContextTypes.contains(field) || (JsonKey.SERVICE_HISTORY.equalsIgnoreCase(field) &&
                  Optional.ofNullable(profileData.get(JsonKey.PROFILE_DETAILS))
                          .filter(Map.class::isInstance)
                          .map(Map.class::cast)
                          .map(details -> details.get(JsonKey.PROFESSIONAL_DETAILS))
                          .filter(List.class::isInstance)
                          .map(List.class::cast)
                          .map(org.apache.commons.collections4.CollectionUtils::isNotEmpty)
                          .orElse(false));

        } else {
          if (JsonKey.EMPLOYMENT_DETAILS.equalsIgnoreCase(field)) {
           isFilled = asMap(profileData.get(JsonKey.PROFILE_DETAILS))
                            .flatMap(details -> asMap(details.get(JsonKey.EMPLOYMENT_DETAILS)))
                            .flatMap(empDetails -> getNonEmptyString(empDetails, JsonKey.ABOUT_ME))
                            .isPresent();
          } else {
            Object value = profileData.getOrDefault(field, nestedData.get(field));
            isFilled = StringUtils.isNotBlank(ObjectUtils.toString(value));
          }
        }
      } catch (Exception e) {
        isFilled = false;
        logger.error("Error checking field completion for user: " + userId + ", field: " + field, e);
      }
      if (isFilled)
        totalCompletion += fieldWeightage;
    }
    profileData.put(JsonKey.PROFILE_UPDATE_COMPLETION, (int) Math.min(100.0, Math.round(totalCompletion * 10.0) / 10.0));
    profileData.put(JsonKey.PROFILE_COMPLETION_PERCENTAGE,Math.min(100.0, Math.round(totalCompletion * 10.0) / 10.0));
  }

  /**
   * All contextType values that have a row in user_extended_profile for the user. Served from the
   * per-user cache ({@code extctx}); on a miss, a single partition read selecting only the
   * contextType column, cached afterwards. cb-ext-userprofile-service evicts the field whenever it
   * writes an extended-profile row.
   */
  private Set<String> fetchExtendedProfileContextTypes(String userId, RequestContext requestContext) {
    List<String> cached = UserInfoCache.getStrings(userId, UserInfoCache.FIELD_EXT_CTX);
    if (cached != null) {
      return new HashSet<>(cached);
    }
    Set<String> contextTypes = new HashSet<>();
    Response cassandraResponse =
        cassandraOperation.getRecordsByProperties(
            JsonKey.SUNBIRD,
            JsonKey.TABLE_USER_EXTENDED_PROFILE,
            Map.of(JsonKey.USERID_KEY, userId),
            Collections.singletonList(JsonKey.CONTEXT_TYPE),
            requestContext);
    List<Map<String, Object>> rows =
        (List<Map<String, Object>>) cassandraResponse.getResult().get(JsonKey.RESPONSE);
    if (rows != null) {
      for (Map<String, Object> row : rows) {
        // column name casing depends on the Cassandra util's column mapping; match leniently
        for (Map.Entry<String, Object> e : row.entrySet()) {
          if (JsonKey.CONTEXT_TYPE.equalsIgnoreCase(e.getKey()) && e.getValue() != null) {
            contextTypes.add(e.getValue().toString());
          }
        }
      }
    }
    UserInfoCache.put(userId, UserInfoCache.FIELD_EXT_CTX, new ArrayList<>(contextTypes));
    return contextTypes;
  }

  private Optional<Map<String, Object>> asMap(Object obj) {
    return Optional.ofNullable(obj)
            .filter(Map.class::isInstance)
            .map(m -> (Map<String, Object>) m);
  }

  private Optional<String> getNonEmptyString(Map<String, Object> map, String key) {
    return Optional.ofNullable(map.get(key))
            .map(Object::toString)
            .filter(s -> !s.trim().isEmpty());
  }

  /**
   * Records mobile app logins in sunbird.user_logins.
   * If mobile_first_login is present, only mobile_last_login is updated.
   * Otherwise both columns are set and a FIRST_LOGIN_MOBILE karma points event is published.
   */
  public Response getUserMobileLoggedInDetails(Request actorMessage) throws Exception {
    RequestContext context = actorMessage.getRequestContext();
    String userId = (String) actorMessage.getContext().get(JsonKey.REQUESTED_BY);
    if (StringUtils.isBlank(userId)) {
      throw new ProjectCommonException(
              ResponseCode.unAuthorized,
              ResponseCode.unAuthorized.getErrorMessage(),
              ResponseCode.UNAUTHORIZED.getResponseCode());
    }

    Map<String, Object> loginRecord = new HashMap<>();
    Response loginResponse =
            cassandraOperation.getRecordsByProperty(
            JsonKey.SUNBIRD, JsonKey.USER_LOGIN, JsonKey.CONSENT_USER_ID,
            Collections.singletonList(userId), context);
    List<Map<String, Object>> loginList =
            (List<Map<String, Object>>) loginResponse.get(JsonKey.RESPONSE);
    if (CollectionUtils.isNotEmpty(loginList)) {
      loginRecord = loginList.get(0);
    }

    Timestamp now = new Timestamp(System.currentTimeMillis());
    Map<String, Object> map = new HashMap<>();
    map.put(JsonKey.CONSENT_USER_ID, userId);
    map.put(JsonKey.MOBILE_LAST_LOGIN, now);

    Object mobileFirstLogin = loginRecord.get(JsonKey.MOBILE_FIRST_LOGIN);
    boolean isMobileFirstLogin = (mobileFirstLogin == null);
    if (isMobileFirstLogin) {
      map.put(JsonKey.MOBILE_FIRST_LOGIN, now);
      cassandraOperation.upsertRecord(JsonKey.SUNBIRD, JsonKey.USER_LOGIN, map, context);
      UserInfoCache.evictFields(userId, UserInfoCache.FIELD_LOGIN);
      mobileFirstLogin = now;

      Map<String, Object> eData = new HashMap<>();
      eData.put(JsonKey.ID, userId);
      eData.put(JsonKey.DEVICE_TYPE_KEY, JsonKey.DEVICE_TYPE_MOBILE);
      eData.put(JsonKey.FIRST_LOGIN, now.getTime());
      Map<String, Object> dataMap = new HashMap<>();
      dataMap.put(JsonKey.EDATA, eData);
      String topic = ProjectUtil.getConfigValue(JsonKey.KARMA_POINTS_UNIFIED_EVENT_TOPIC);
      InstructionEventGenerator.createFirstLoginDetailsEvent(
              userId, topic, dataMap, JsonKey.EVENT_TYPE_MOBILE_FIRST_LOGIN,
              Integer.parseInt(ProjectUtil.getConfigValue(JsonKey.KAFKA_MOBILE_FIRST_LOGIN_EVENT_VERSION)));
      logger.info(context, "getUserMobileLoggedInDetails: FIRST_LOGIN_MOBILE event sent for userId: " + userId);
    } else {
      cassandraOperation.upsertRecord(JsonKey.SUNBIRD, JsonKey.USER_LOGIN, map, context);
      UserInfoCache.evictFields(userId, UserInfoCache.FIELD_LOGIN);
    }

    Response response = new Response();
    response.put(JsonKey.RESPONSE, JsonKey.SUCCESS);
    response.put(JsonKey.USER_ID, userId);
    response.put(JsonKey.MOBILE_FIRST_LOGIN, mobileFirstLogin);
    response.put(JsonKey.MOBILE_LAST_LOGIN, now);
    response.put(JsonKey.IS_MOBILE_FIRST_LOGIN, isMobileFirstLogin);
    return response;
  }
}
