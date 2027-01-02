"""Fail closed on missing/skipped tests; publish only allowlisted test metadata."""
import argparse
import json
import os
import re
import stat
import subprocess
import time
from decimal import Decimal
from pathlib import Path
import xml.etree.ElementTree as ET


def elapsed_ms(value):
    # Finite Surefire seconds only; no properties/messages/paths or non-finite values.
    if not isinstance(value, str) or not re.fullmatch(r'[0-9]{1,5}(?:\.[0-9]{1,9})?', value):
        return None
    seconds = Decimal(value)
    return int(seconds * 1000) if seconds <= 86400 else None


def suite_timing(suite, canonical_name, canonical_cases):
    # Called only after the existing validator accepted names, outcomes and counts.
    return {'class': canonical_name, 'elapsedMs': elapsed_ms(suite.get('time')),
            'cases': [{'method': method, 'elapsedMs': elapsed_ms(case.get('time'))}
                      for method, case in canonical_cases]}


def performance_report(mode, suites, verification_passed, inventory=None):
    expected = expected_suites(mode) if inventory is None else inventory
    measured = sum(suite['elapsedMs'] is not None for suite in suites)
    case_count = sum(len(suite['cases']) for suite in suites)
    measured_cases = sum(case['elapsedMs'] is not None for suite in suites for case in suite['cases'])
    inventory_complete = (set(expected) == {suite['class'] for suite in suites}
                          and all(set(expected[suite['class']]) == {case['method'] for case in suite['cases']}
                                  for suite in suites))
    complete = bool(suites) and inventory_complete and measured == len(suites) and measured_cases == case_count
    return {'schemaVersion': 1, 'mode': mode,
            'verification': 'PASS' if verification_passed else 'FAIL',
            'timingStatus': 'AVAILABLE' if complete else 'PARTIAL' if measured or measured_cases else 'UNAVAILABLE',
            'inventoryComplete': inventory_complete,
            'requiredSuites': len(expected), 'reportedSuites': len(suites),
            'requiredCases': sum(len(methods) for methods in expected.values()), 'reportedCases': case_count,
            # Suite time includes setup/teardown; never add it to case time or call it wall time.
            'suites': sorted(suites, key=lambda suite: suite['class'])}

BASE = 'com.elogistic.backend.'
REQUIRED = {
    BASE + 'demo.PostgresTestcontainersTests': '''ownedDatabaseReleaseRetainsNeighborAndRefusesMismatchedIdentity
ownedDatabaseReleaseRefusesLiveConnectionsAndChangedOwner ownedDatabaseReleaseWaitsForOwnerToCloseConnectionWithoutForce
actualPostgres18UsesPinnedIsolatedContainer coldStartAppliesV1AndV2
validateAndRerunPreserveDataAndChecksums upgradeV1ToV2PreservesExistingData schemasAndObjectsBelongToOwner
runtimeCannotDdlAssumeOwnerOrReadHistory restartPreservesCommittedDataAndHistory'''.split(),
    BASE + 'testsupport.TestcontainersRuntimePolicyTests': '''pinsApprovedImagesAndRejectsUnknownImages
rejectsDisabledRyukPrivilegedChecksAndReuse rejectsPrivilegedAndHostNetworkCommands
bindsPublishedPortsToLoopbackWithRandomHostPorts rejectsOperationsOnForeignResources
policyDoesNotAddSocketMountsOrPrivilegeToDatabaseCommand'''.split(),
    BASE + 'demo.FoundationProfileTests': ['existingDemoHasNoRedisOrRabbitClientsOrContributors'],
    BASE + 'platform.internal.infrastructure.FoundationConfigurationTests': '''rejectsIncompleteProfileCombination
rejectsEachMissingOrBlankCredentialWithoutExposingValues acceptsExplicitProfilesWithRequiredCredentials'''.split(),
    BASE + 'demo.FoundationDependencyTests': '''cachedNativeRabbitProbeNeedsActiveCommunication
authenticatedRedisRejectsWrongPasswordDefaultUserAndWrites authenticatedRabbitRejectsWrongCredentialsVhostAndResourceCreation
activeProbeReleasesConnectionsAndLeavesApplicationPolicyUnchanged fullProfileProbesAreStatusOnlyAndManagementRemainsRestricted'''.split(),
    BASE + 'architecture.ArchitectureTests': '''productionScopeIsRealAndExcludesNegativeFixtures
packagesMatchApprovedModuleStructure modulesOnlyUsePublicApis publicApisDoNotLeakInternals
modulesFollowApprovedDependencyDirection domainIsIndependentOfOuterLayers applicationDependsInward
infrastructureDoesNotDependOnWeb webDoesNotUsePersistenceAdapters controllersDoNotOwnTransactions
moduleGraphHasNoCycles'''.split(),
    BASE + 'architecture.ArchitectureNegativeFixtureTests': '''financeCannotUseOrderInternalRepository
identityCannotCallMerchantEvenThroughPublicApi publicApiCannotLeakOrderDomain moduleCycleIsDetected
domainCannotUseJdbc applicationCannotDependOnItsAdapter webCannotCallRepositoryAdapter
infrastructureCannotDependOnHttpAdapter controllerCannotDeclareTransaction ordersCannotUseBroadAccountView
ordersDomainCannotUseIdentityActor minimalTrustedActorIsAllowedAtApplicationBoundary dispatchNetworkExceptionAllowsOnlyIssuedCommandTypes'''.split(),
    BASE + 'BackendApplicationTests': ['contextLoads'],
    BASE + 'demo.DemoAuthenticationTests': '''loginMeAndHashedPassword wrongPasswordAndDisabledLogin
anonymousUnauthorizedAndWrongRoleForbidden accountStatusAndRoleRecheckedAfterIssue
tamperedTokenAndClientRoleInjectionRejected rateLimitFailedLogins signedExpiredTokenRejected'''.split(),
    BASE + 'demo.DemoSecurityEvidenceTests': '''credentialsAndBearerTokenDoNotAppearInApplicationLogs
signingConfigurationFailsFastWhenMissingOrWeak'''.split(),
    BASE + 'demo.FoundationHealthTests': '''healthyProbesUseConfiguredDatabaseAndHideDetails
refusingTrafficIs503WhileLivenessStaysUp onlyExactAnonymousGetProbesAreAllowed
exhaustedRealPoolReturns503WithinAcquisitionBudgetAndRecovers'''.split(),
    BASE + 'demo.PostgresHealthSafetyTests': '''longRuntimeReadAndPhysicalReuseRemainSafeAfterSuccessfulProbe
concurrentLongReadIsNotInterruptedByExhaustedPoolProbe terminatedPhysicalConnectionIsDiscardedAndReplacementIsSafe
stalledSocketProbeIsBoundedEvictsAndRecoversWithoutTimeoutLeak'''.split(),
    BASE + 'demo.DemoShipmentTests': '''actorMerchantOwnershipIsRecheckedFromDatabase ownDraftAndCrossMerchantIsolation
createReplayConflictAndReferenceUniqueness validationOwnerAndStatusInjectionRejected
cancelGuardReplayAndImmutableEvents concurrentCreateHasOneEffect databaseConstraintAndAdminSummary'''.split(),
    BASE + 'demo.PostgresFoundationTests': '''actualPostgresAndSeparateMigrationPrincipal
nineSchemasAndTablesBelongToOwner runtimeCannotDdlAssumeOwnerOrReadHistory
eventsAndReceiptsCannotBeChangedByRuntime validateAndRerunPreserveDataAndChecksums
versionOneToTwoUpgradePreservesExistingTechnicalData failedForeignKeyRollsBackWholeTransaction
concurrentCancelHasOneEventAndReceipt'''.split(),
}
# Source-reviewed S2 inventory. Finite invocation indices come from the Java
# MethodSource fixtures, never from observed reports or arbitrary display names.
S2_REQUIRED = {
    BASE + 'identity.internal.application.TokenConfigurationEvidenceTests': [
        'missingEnvironmentPlaceholderRejectsContext(CapturedOutput)',
        *[f'shortOrBlankSecretRejectsContextWithoutEcho(String, String, CapturedOutput)[{i}]' for i in range(1, 6)],
        *[f'supportedByteBoundariesInstantiateService(String, String, int, CapturedOutput)[{i}]' for i in range(1, 7)],
        *[f'whitespaceOnlySecretMustRejectContext(String, String)[{i}]' for i in range(1, 4)],
        *[f'blankSecretFailsForValidationCauseWithoutValueDisclosure(String, String, CapturedOutput)[{i}]' for i in range(1, 4)],
        'directNullConstructorInputRetainsExistingRejection',
        'paddedSecretSignsAndVerifiesWithoutNormalization(CapturedOutput)',
    ],
    BASE + 'identity.internal.infrastructure.DemoSeedConfigurationEvidenceTests': [
        *[f'invalidAbsentAccountPasswordFailsBeforeThatAccountMutation(String, int, String)[{i}]' for i in range(1, 16)],
        *[f'sourceCharacterBoundariesControlFirstAccountMutation(String, int, boolean)[{i}]' for i in range(1, 5)],
        'multibyteSeedBoundaryUsesJavaCharactersNotTokenBytePolicy',
        *[f'existingAccountDoesNotRequireItsMissingPassword(String, int)[{i}]' for i in range(1, 6)],
        'disabledOrAbsentSeedFlagDoesNotCreateRunnerOrMutateFakePersistence',
        'creatingEnabledRunnerBeanAloneDoesNotExecuteApplicationRunner',
        *[f'whitespaceOnlySeedPasswordMustBeRejected(String, int)[{i}]' for i in range(1, 6)],
        *[f'blankPasswordValidationPrecedesEncodingAndMutationOfTheAbsentAccount(String, int)[{i}]' for i in range(1, 6)],
        'validPaddedPasswordReachesEncoderUnchangedAndSeedingRemainsIdempotent',
    ],
    BASE + 'platform.internal.infrastructure.FoundationContextEvidenceTests': [
        *[f'invalidCredentialPreventsContextRefresh(String, String, String, CapturedOutput)[{i}]' for i in range(1, 13)],
        *[f'incompleteProfilesRejectContext(String, String[])[{i}]' for i in range(1, 4)],
        'defaultProfileDoesNotCreateFoundationBeans',
        'validFoundationConfigurationRefreshesWithoutClientConnections(CapturedOutput)',
    ],
    BASE + 'platform.internal.infrastructure.PostgresConfigurationEvidenceTests': [
        *[f'missingPlaceholderFailsExplicitResolutionWithoutNetwork(String, String, String, String)[{i}]' for i in range(1, 15)],
        *[f'blankValuesAreNotRejectedAtPropertyResolutionBoundary(String, String, String, String)[{i}]' for i in range(1, 15)],
        'validPostgresPropertiesKeepRuntimeAndMigratorResponsibilitiesDistinct',
        'migrationOnlyNeedsGrantTargetButNotRuntimePasswordOrToken',
        'runtimeOnlyResolvesRuntimePropertiesWithoutUnusedMigrationVariables',
        'invalidMigrationBooleanHasConfigurationConversionFailure',
        'jdbcUrlSyntaxCheckDoesNotOpenConnection',
        'unrelatedDemoModeDoesNotRequirePostgresOrFoundationVariables',
    ],
}
REQUIRED.update(S2_REQUIRED)
# Source/MethodSource-reviewed seed preflight inventory: 65 invocations + 9
# singletons. These finite signatures/indices are not inferred from reports.
SEED_PREFLIGHT = BASE + 'identity.internal.infrastructure.DemoSeedPreflightTests'
SEED_PREFLIGHT_REQUIRED = [
    *[f'invalidMissingAccountFailsPreflightWithoutEncodingOrWriting(String, String, String)[{i}]' for i in range(1, 26)],
    *[f'pinnedBCryptCharacterization(String, String, int, int, boolean, boolean)[{i}]' for i in range(1, 16)],
    *[f'preflightKeepsCharacterRulesAndRejectsEncoderByteOverflow(String, String, int, int, boolean, boolean)[{i}]' for i in range(1, 16)],
    *[f'byteOverflowFailsBeforeEncodingForEveryMissingAccount(String)[{i}]' for i in range(1, 6)],
    *[f'existingAccountExemptionIgnoresUnusedInvalidPasswords(String, String)[{i}]' for i in range(1, 6)],
    'existingAccountsNeedNoPasswordsAndMixedStateChecksOnlyMissingAccounts',
    'externalDeletionAfterPreflightStillRejectsMissingPasswordInsteadOfUnsafeCreation',
    'invalidPreflightAbortsRefreshBeforeSmartLifecycleCanStart',
    'validReadOnlyPreflightAllowsLifecycleThenRunnerCreatesAccounts',
    'disabledAbsentOrNonDemoSeedDoesNotCreatePreflightOrQueryAccounts',
    'actualH2ProxyRollbackBCryptAndExistingIdentityArePreserved',
    'nullRequiredValueHasSanitizedConfigurationRejection',
    'pinnedEncoderNullBehaviorDoesNotReplaceApplicationNonNullPolicy',
    'malformedJavaUnicodeUsesSameUtf8ReplacementAsEncoder',
]
REQUIRED[SEED_PREFLIGHT] = SEED_PREFLIGHT_REQUIRED
IDENTITY_MIGRATION = BASE + 'identity.internal.infrastructure.IdentityMigrationTests'
# Finite source-reviewed T-002-03 inventory, not inferred from observed XML.
REQUIRED[IDENTITY_MIGRATION] = [
    'coldStartValidateAndRerunPreserveHistoryAndIdentityData',
    'upgradeV2PreservesAllDemoTablesWithoutImportingAccounts',
    'ownerOwnsEightTablesIndexesAndOnlyIdentityForeignKeys',
    'usernamesRemainExactCaseUnicodeAndRejectDuplicatesBlankAndNull',
    'accountLifecycleRequiresVerifiedActivatedCredentialAndPositiveVersions',
    'grantsAllowMultipleScopesButRejectDuplicatesInvalidScopesAndMissingAccounts',
    'sessionsRejectInvalidDeadlinesMissingAccountsAndNullExpiry',
    'refreshHashesMustBeUniqueCorrectSizeAndHaveExistingSession',
    'refreshLineageCannotCrossFamiliesForkOrHaveTwoLiveMembers',
    'proofPurposeLifetimeHashAndSingleOutstandingProofAreEnforced',
    'csrfSupportsPreauthAndSessionBindingButRejectsBadHashesAndReferences',
    'receiptsBindActorProofOrPreauthWithoutExistenceDisclosureOrDuplicateKey',
    'runtimeCanAppendAuditButCannotDdlDeleteAccountsOrMutateAuditAndReceipts',
    'realmRegistryStartsInactiveAndRuntimeCannotRegisterOrActivate',
    'realmForeignKeyRejectsUnknownIdentityButPreservesExternalScope',
    'realmUpgradePreservesV3DataAndChecksums',
    'unmatchedLegacyIdentityScopeStopsRealmUpgradeAtomically',
    'bootstrapCreatesPendingOnlyAndDuplicateCannotTakeOverAnAccount',
    'realmActivationRequiresVerifiedInvitationAndCannotBeReplayedOrReactivated',
    'bootstrapAuditFailureRollsBackPendingAccountGrantAndRealmBinding',
    'inactiveRealmIsNotEnoughToCreateActiveAdministrativeAuthority',
    'invitationV5UpgradePreservesLegacyProofsDataAndChecksums',
    'invitationOutboxEnforcesProofAssociationUniquenessAndProtectedShape',
    'invitationOutboxOwnershipAndRuntimePrivilegesRemainNarrow',
    'preexistingSchemaDriftFailsWithoutBaselineOrRepair',
]
# T-002-04 source-reviewed plain-Jupiter identities; required in H2 and PostgreSQL.
IDENTITY_DOMAIN_REQUIRED = {
    BASE + 'identity.internal.domain.IdentityAccountTests': [
        'provisioningRequiresExplicitAuthorityAndCreatesOnlyPendingAccount',
        'activationReturnsAccountAndConsumedInvitationWithoutMutatingOriginals',
        'activationRejectsWrongSubjectPurposeExpiredProofAndWeakPassword',
        'activationRejectsDisabledPendingAndAlreadyActiveAccounts',
        'disableAndReactivatePreserveActivationButNeverRestoreOldSessions',
        'repeatedDisableAndInvalidReactivationAreRejected',
        'passwordResetConsumesRecoveryAndInvalidatesPreviousAuthVersion',
        'recoveryRequiresActiveVerifiedAccountAndStoredEmailMatch',
        'restoreRejectsImpossibleActivationCombinations',
        'staleVersionPreventsLifecycleOrProofCommitResult',
    ],
    BASE + 'identity.internal.domain.IdentityAuthorizationTests': [
        'authorizedReplacementKeepsMultipleScopesAndInvalidatesSessions',
        'replacementRequiresAuthorityOverUnionIncludingRemovedGrants',
        'proposedGrantsNeedExplicitAssignabilityWithoutScopeCrossProduct',
        'missingProviderAndNonManagementActorDefaultDeny',
        'snapshotBindsActorAuthVersionTargetAndVersionEvenWhenGrantsEmpty',
        'selfDisableAndSelfGrantReplacementAreAlwaysRejected',
        'lastActiveAdminCannotBeDisabledOrLoseManagementRole',
        'emptyReplacementIsAllowedForNonAdminButDuplicatesAreRejected',
        'functionalAccessRequiresExactRoleAndScopeWithoutAdminFinanceFallback',
        'authorityCollectionsAreCopiedAndStaleExpectedVersionIsRejected',
    ],
    BASE + 'identity.internal.domain.IdentityProofAndRefreshTests': [
        'proofLifetimesAndExactExpiryBoundariesMatchAcceptedPolicy',
        'consumedOrRevokedProofCannotBeReusedOrResurrected',
        'proofRejectsWrongPurposeSubjectAndInvalidTime',
        'proofRestoreAndIssueRejectImpossibleStatesOrEligibility',
        'refreshRotationConsumesPreviousMemberAndPreservesSessionDeadlines',
        'consumedRefreshReplayRevokesFamilyAndSessionWithoutGrace',
        'revokedFamilyRejectsCurrentTokenRatherThanRotating',
        'unknownRefreshDoesNotRevokeLegitimateFamilyAndSuccessorCannotBeReused',
        'refreshRequiresMatchingFamilyAccountAndCurrentSession',
        'refreshExpiryAndRestoredMemberStateAreValidated',
    ],
    BASE + 'identity.internal.domain.IdentitySessionTests': [
        'openingSessionSetsAcceptedAbsoluteIdleAndAccessBounds',
        'idleAdmissionIsValidBeforeDeadlineButNotAtOrAfter',
        'explicitActivityExtendsIdleButPollingAndRefreshDoNot',
        'absoluteBoundaryCapsIdleAndJwtEvenAfterMeaningfulActivity',
        'jwtLifetimeAlsoCannotExceedIdleDeadline',
        'revokedSessionCannotBeAdmittedAndRevocationIsIdempotent',
        'accountBindingStatusAndAuthVersionAreRechecked',
        'invalidRestoredDeadlinesAreRejected',
        'expiredActivityCannotResurrectSessionAndClockRollbackIsDenied',
    ],
    BASE + 'identity.internal.domain.IdentityValueTests': [
        'usernamePreservesExactCaseUnicodeAndPadding',
        'usernameUsesCodePointsAndContractWhitespaceBoundaries',
        'newPasswordEnforcesCodePointMinimumAndUtf8Maximum',
        'loginAllowsLegacyMinimumWithoutRelaxingByteLimit',
        'passwordRejectsMalformedUnicodeAndDoesNotTransformInput',
        'valueObjectsRejectMissingScopeAndDoNotInventRoleCatalog',
        'versionsRejectInvalidStaleAndOverflowWithoutWrapping',
        'collectionsAreDefensiveAndDuplicateInputIsRejected',
        'sensitiveValuesAndExceptionsHaveRedactedRepresentations',
    ],
}
REQUIRED.update(IDENTITY_DOMAIN_REQUIRED)
IDENTITY_GRANTS = BASE + 'identity.internal.infrastructure.IdentityGrantApplicationTests'
# T-002-05 finite, reviewed PostgreSQL-only transaction suite; no valid skips.
REQUIRED[IDENTITY_GRANTS] = [
    'authorizedReplacementPersistsMultipleScopesVersionsAuditAndReceipt',
    'allTargetSessionsAndRefreshTokensAreRevokedWithoutTouchingActor',
    'authorizedReplayPrecedesStaleVersionAndDoesNotRepeatEffects',
    'reorderedGrantSetHasSameCanonicalReceiptFingerprint',
    'sameKeyChangedPayloadConflictsWithoutWrites',
    'sameKeyChangedTargetConflictsWithoutWrites',
    'sameKeyChangedExpectedVersionConflictsBeforeStaleCheck',
    'sameKeyChangedReasonConflictsWithoutWrites',
    'revokedActorSessionCannotReplayReceipt',
    'lostManagementAuthorityCannotReplayReceipt',
    'missingOwnerProviderDefaultsDenyEvenForEmptyTarget',
    'partialAuthorityCannotRemoveHiddenCurrentGrant',
    'requestedGrantOutsideAssignableScopeIsDenied',
    'nonManagementActorCannotUsePermissiveOwnerFixture',
    'selfGrantManagementIsForbidden',
    'lastAdministratorCannotRemoveItsOwnManagementGrant',
    'staleNonReplayVersionIsRejectedWithoutWrites',
    'duplicateGrantsAreRejectedWithoutWrites',
    'emptyReplacementIsRejectedByAcceptedContractBoundary',
    'malformedScopeIsRejectedWithoutWrites',
    'unknownResourceScopeIsNotGrantedImplicitly',
    'missingAndUnauthorizedTargetsHaveSameSafeClassification',
    'disabledActorCannotSubmitCommand',
    'expiredSessionAndChangedAuthVersionAreRejected',
    'invalidCommandMetadataDoesNotMutateState',
    'disabledTargetStaysDisabledAndDoesNotRegainSessions',
    'auditWriteFailureRollsBackAllSecurityEffects',
    'receiptWriteFailureRollsBackAuditAndAllSecurityEffects',
    'refreshRevocationFailureRollsBackSessionAndGrantWrites',
    'concurrentVersionsProduceOneMutationAndOneStaleResult',
    'concurrentSameKeyCommandsCreateOneReceiptAndOneAudit',
    'concurrentOppositeAdminRemovalCannotRemoveLastAdministrator',
    'resultContainsOnlyAcceptedAccountFieldsAndRedactsToString',
]
IDENTITY_AUTHORITY_UNIT = BASE + 'identity.internal.application.FailClosedGrantAuthorityTests'
REQUIRED[IDENTITY_AUTHORITY_UNIT] = [
    'missingProviderDeniesWithoutInventingIdentityScopeAuthority',
    'nullProviderResultDeniesWithoutFallback',
    'providerFailureIsDeniedWithoutExposingItsMessage',
    'disabledActorNeverReachesProvider',
    'unrelatedRoleNeverEstablishesManagementAuthority',
    'missingActorTargetOrRequestedContextDeniesBeforeProvider',
    'trustedDelegateReceivesExactCurrentSnapshotsAndImmutableRequestedSet',
    'vmErrorsAreNotSwallowedAsOrdinaryProviderUnavailability',
    'emptyTargetIsDeniedBeforeAnAllowingDelegate',
]
IDENTITY_AUTHORITY_PG_REQUIRED = [
    'productionDefaultCompositionDeniesWithoutResourceContracts',
    'productionProviderFailureIsSanitizedBeforeReceiptDisclosure',
    'productionIncompleteOwnerContextCannotRemoveHiddenGrants',
    'productionMissingProviderRejectsEvenAnEmptyTargetGrantSet',
    'productionDisabledActorIsRejectedBeforeAuthorityLookup',
    'productionRevokedOrExpiredSessionIsRejectedBeforeAuthorityLookup',
    'productionStaleAuthorizationVersionIsRejectedBeforeAuthorityLookup',
    'productionSnapshotSubstitutionAndUnassignableScopeAreRejected',
    'productionSelfManagementPreservesSpecificDomainDenial',
    'productionConcurrentAuthorizationVersionChangeIsObservedAfterLock',
    'productionConcurrentManagementGrantLossIsObservedAfterLock',
    'productionEmptyTargetIsDeniedBeforeAnAllowingDelegate',
]
REQUIRED[IDENTITY_GRANTS] += IDENTITY_AUTHORITY_PG_REQUIRED
IDENTITY_REALM_UNIT = BASE + 'identity.internal.application.IdentityRealmGrantPolicyTests'
REQUIRED[IDENTITY_REALM_UNIT] = [
    'exactCurrentSameRealmPairProducesBoundedAuthority',
    'missingRegisteredRealmNeverAuthorizes',
    'ordinaryGrantPossessionNeverDelegatesManagement',
    'targetMustHaveActualSameRealmManagementContext',
    'crossRealmActorCannotManageMatchingTarget',
    'unrelatedRequestedAndHiddenCurrentGrantDenyEntireReplacement',
    'disabledActorAndMissingInputsDeny',
    'existingDomainStillRejectsSelfManagement',
]
IDENTITY_REALM_PG_REQUIRED = [
    'realmProductionPerformsExactSameRealmReplacementAndAuthorizedReplay',
    'realmProductionRejectsInactiveAndMissingRegistryWithoutDisclosure',
    'realmProductionRejectsExternalOrHiddenCurrentGrants',
    'realmProductionPreservesSessionSelfAndVersionGuards',
    'realmProductionRollsBackOnAuditFailure',
    'realmProductionRequiresSameTransactionAndAdministrationLock',
    'realmDeactivationPrecedingAdmissionDeniesWaitingProductionCommand',
]
REQUIRED[IDENTITY_GRANTS] += IDENTITY_REALM_PG_REQUIRED
IDENTITY_PROVISION_UNIT = BASE + 'identity.internal.application.IdentityProvisionInputTests'
REQUIRED[IDENTITY_PROVISION_UNIT] = [
    'exactUsernameAndContactAreNotNormalized',
    'displayNameCountsUnicodeCodePointsAndRejectsMalformedText',
    'missingKeysOrRequiredFieldsAreRejectedWithoutEcho',
    'grantSetRejectsEmptyDuplicateAndMalformedMembers',
    'emailMatchesAcceptedFullFormatRatherThanTrimming',
    'fingerprintBindsEveryPayloadFieldAndIgnoresGrantOrder',
    'commandAndValidatedInputAreImmutableAndRedacted',
    'explicitInitialPairBindsActorAndNewPendingTarget',
    'unsupportedOrCrossRealmInitialGrantsCannotDelegate',
    'initialAuthorityRequiresActiveActorRealmAndFreshUnverifiedTarget',
    'provisioningDoesNotRelaxReplacementEmptyTargetGuard',
    'domainProvisioningRemainsPendingUnverifiedAndVersionOne',
]
IDENTITY_PROVISION_PG_REQUIRED = [
    'provisionPersistsPendingInitialPairProofAuditReceiptAndTestIntent',
    'provisionExactReplayDoesNotRepeatAccountProofAuditOrDelivery',
    'provisionConflictingPayloadKeyDoesNotDiscloseOrRepeatEffects',
    'provisionDuplicateUsernameCannotTakeOverExistingAccount',
    'provisionUnauthenticatedAndUnknownSessionsMakeNoWrites',
    'provisionRevokedSessionCannotUseCurrentAdministrativeGrant',
    'provisionExpiredSessionFailsBeforeContactLookup',
    'provisionDisabledActorAndStaleAuthVersionAreRejected',
    'provisionInactiveUnknownAndCrossRealmAuthorityFailClosed',
    'provisionExternalMixedAndOrdinaryRoleRequestsNeverAssignGrants',
    'provisionMissingDurableInvitationAdapterFailsBeforeWrites',
    'provisionInvalidPreparedProofClosesMaterialWithoutPartialAccount',
    'provisionGrantProofDeliveryAuditAndReceiptFaultsRollBackAtomically',
    'provisionConcurrentSameKeyHasOneAccountProofAndTestIntent',
    'provisionConcurrentUsernameConflictHasNoLoserEffects',
    'provisionReplayRechecksStoredTargetGrantUnionAndCurrentSession',
    'provisionCannotActivateRealmAccountOrIssueSessions',
    'provisionWaitsForConcurrentActorAndRealmStateBeforeAdmission',
]
REQUIRED[IDENTITY_GRANTS] += IDENTITY_PROVISION_PG_REQUIRED
IDENTITY_INVITATION_UNIT = BASE + 'identity.internal.infrastructure.InvitationProtectionTests'
REQUIRED[IDENTITY_INVITATION_UNIT] = [
    'freshTokensHaveFullUrlSafeEncodingAndDistinctProtectedValues',
    'verifierAcceptsOnlyExactTokenAndBoundProofAccountPurposeAndTimes',
    'exactExpiryAndConsumedRevokedOrFutureProofFailClosed',
    'missingMalformedAndSharedPurposeKeysAreRejectedWithoutValues',
    'keysAreDefensivelyCopiedAndOldKeysSupportRotation',
    'aeadRejectsCiphertextNonceAndContextTampering',
    'malformedNoncanonicalOrUnknownVerifierNeverAuthenticates',
    'protectedBuffersAreDefensiveRedactedAndDestroyedOnClose',
    'persistedMicrosecondPrecisionIsMandatoryForAuthenticatedContext',
    'deliveryPolicyRequiresExplicitBoundedAttemptsAndBudgets',
]
IDENTITY_INVITATION_PG_REQUIRED = [
    'secureProvisionQueuesEncryptedIntentWithMatchingHmac',
    'secureProvisionReplayAndConflictingKeyNeverRegenerateOutbox',
    'secureProvisionEveryMandatoryPersistenceFailureRollsBack',
    'secureProvisionConcurrentKeyAndUsernameHaveOneDurableEffect',
    'secureOutboxClaimLeaseRecoveryRejectsStaleOwner',
    'secureOutboxConcurrentClaimsHaveExactlyOneLease',
    'secureOutboxSentClearsPayloadWithoutConsumingOrActivating',
    'secureOutboxTransientRetriesAreBoundedAndExhaustionPurges',
    'secureOutboxPermanentFailurePurgesWithoutBusinessMutation',
    'secureOutboxExpiryRevocationAndConsumptionPurgeOnlyPayloads',
    'secureOutboxCurrentRealmAndGrantStateGateDelivery',
    'secureOutboxTamperingCannotProducePlaintextDelivery',
    'secureOutboxRotationReadsPersistedOldKeyIdentity',
    'secureOutboxMissingKeysOrRuntimeInsertPrivilegeCannotCommit',
    'secureOutboxRejectsIntentOutsideTheProvisionTransaction',
]
REQUIRED[IDENTITY_GRANTS] += IDENTITY_INVITATION_PG_REQUIRED

IDENTITY_ACTIVATION_UNIT = BASE + 'identity.internal.application.IdentityInvitationActivationTests'
IDENTITY_ACTIVATION_UNIT_REQUIRED = [
    'validActivationInvokesAllWritesInsideTheTransaction',
    'missingCommandIdentifiersFailBeforeTheStore',
    'invalidNewPasswordsNeverReachPersistence',
    'passwordUnicodeAndUtf8BoundsReuseTheDomainPolicy',
    'invalidTokenCannotReachReceiptOrPasswordHashing',
    'unavailableRealmCannotReachPasswordHashing',
    'consumedProofWithoutExactReceiptCannotActivate',
    'exactConsumedProofReceiptReplayHasNoWrites',
    'changedReceiptFingerprintConflictsBeforeAnyWrite',
    'replayRequiresCurrentActiveAccountAndRetainedVersion',
    'receiptRetentionCannotBeShortenedBelowTwentyFourHours',
    'commandBuffersAreCopiedRedactedAndClosed',
]
REQUIRED[IDENTITY_ACTIVATION_UNIT] = IDENTITY_ACTIVATION_UNIT_REQUIRED
IDENTITY_ACTIVATION_PG_REQUIRED = [
    'activationCommitsVerifierProofVersionsAuditReceiptWithoutSession',
    'activationExactReceiptReplayHasNoSecondEffect',
    'activationChangedPasswordConflictsOnTheBoundReceipt',
    'activationWrongTokenAndUnknownLocatorCannotAuthenticate',
    'activationExactExpiryAndFutureProofFailClosed',
    'activationConsumedAndRevokedProofCannotBeUsedAgain',
    'activationWrongPurposeAndAccountBindingAreRejected',
    'activationDisabledPendingAccountIsNotReactivated',
    'activationInactiveRealmAndRemovedGrantDeny',
    'activationPasswordBoundsPrecedeEveryPersistentWrite',
    'activationPasswordWriteFailureRollsBackAllEffects',
    'activationAuditFailureRollsBackAllEffects',
    'activationReceiptFailureRollsBackAllEffects',
    'activationProofConsumptionFailureRollsBackPassword',
    'activationPayloadClearFailureRollsBackConsumption',
    'activationConcurrentDifferentKeysConsumeExactlyOnce',
    'activationConcurrentSameKeyHasOneDurableEffect',
    'activationRetiredKeyRotationSupportsReplayAndMissingKeyDenies',
    'activationOptimisticVersionMismatchRollsBackTheTransaction',
    'activationRedactsSecretsRevokesOldSessionsAndDeniesStaleDelivery',
]
REQUIRED[IDENTITY_GRANTS] += IDENTITY_ACTIVATION_PG_REQUIRED
IDENTITY_SESSION_UNIT = BASE + 'identity.internal.application.IdentitySessionApplicationTests'
IDENTITY_SESSION_UNIT_REQUIRED = ['loginCreatesSessionRefreshAndAuditInOneTransaction', 'shorterStaffLifetimeBindsLoginRotationAndExactExpiry', 'wrongPasswordHasNoWrites', 'unknownAccountStillPerformsCredentialComparison', 'pendingAndDisabledAccountsCannotLogin', 'inactiveRealmDeniesLogin', 'missingAdmissionCannotCompose', 'deniedAdmissionPrecedesCredentialLookup', 'invalidUsernameAndOversizedLoginPasswordFailWithoutStore', 'refreshRotatesWithoutExtendingSessionDeadlines', 'consumedRefreshCommitsRevocationBeforeReplayDenial', 'unknownRefreshDoesNotResolveAnAccount', 'staleAuthorizationVersionDeniesRefresh', 'expiredAndRevokedSessionsCannotRefresh', 'sessionAccountSubstitutionCannotRefresh', 'logoutWithoutCookieStillRequiresAdmission', 'logoutRevokesOnlyResolvedSessionAndIsIdempotent', 'expiredLogoutCanRevokeWithoutRestoringSession', 'tokenBuffersAndResultsAreCopiedRedactedAndClosed', 'refreshMaterialIsRandomCanonicalAndDigested', 'legacyPasswordUsesBcryptWithoutNewPasswordMinimum', 'constructingSessionCredentialsDoesNotRehashUnusedDummyPasswords', 'missingVerifierStillPaysBCrypt12ComparisonWithoutAuthentication', 'storeRejectsActualAmbientTransactionBeforeJdbcAccess', 'storeRejectsAmbientSynchronizationBeforeJdbcAccess', 'storeRejectsBoundDataSourceBeforeJdbcAccess', 'storeRejectsUnknownBoundResourceBeforeJdbcAccess']
REQUIRED[IDENTITY_SESSION_UNIT] = IDENTITY_SESSION_UNIT_REQUIRED
IDENTITY_SESSION_PG_REQUIRED = ['sessionLoginPersistsOnlyDigestSessionAndAudit', 'sessionInvalidAndUnknownCredentialsHaveSameNoWriteOutcome', 'sessionPendingAndDisabledAccountsCannotLogin', 'sessionInactiveRealmAndUnsupportedScopeFailClosed', 'sessionRefreshRotatesPredecessorAndPreservesDeadlines', 'sessionReplayCommitsFamilyRevocationBeforeDenial', 'sessionConcurrentRefreshHasOneRotationThenReplayRevocation', 'sessionExactIdleAndAbsoluteExpiryRejectRefresh', 'sessionStaleAuthVersionAndDisabledAccountRejectRefresh', 'sessionRealmDeactivationRejectsRefreshWithoutMutation', 'sessionLogoutPreservesOtherAccountsAndIsIdempotent', 'sessionExpiredLogoutAndMissingCookieDoNotRestoreSessions', 'sessionLoginMandatoryWriteFailuresRollBackEverything', 'sessionRefreshSuccessorFailureRollsBackConsumption', 'sessionReplayAuditFailureRollsBackRevocation', 'sessionAdmissionMustBindTheAuthoritativeFamily', 'sessionPasswordsAndRawRefreshNeverEnterPersistedRows', 'sessionWaitingLoginObservesConcurrentRealmDeactivation', 'sessionAmbientRefreshRejectedBeforeRotationAndCallerCommit', 'sessionAmbientReplayRejectedBeforeCallerRollback', 'sessionDirectReplayRevocationAndAuditAreIndependentlyCommitted', 'sessionAmbientLoginRejectedBeforeCallerCommit', 'sessionAmbientLogoutRejectedBeforeCallerRollback']
REQUIRED[IDENTITY_GRANTS] += IDENTITY_SESSION_PG_REQUIRED
IDENTITY_CURRENT_SESSION_UNIT = BASE + 'identity.internal.application.IdentityCurrentSessionApplicationTests'
IDENTITY_CURRENT_SESSION_UNIT_REQUIRED = ['currentMeReturnsApprovedAccountWithoutActivityMutation', 'meaningfulActivityUsesDistinctTrustedAdmissionAndDomainTransition', 'repeatedActivityAtSameInstantDoesNotWrite', 'missingAdmissionCannotCompose', 'missingRequestIdCannotReachAdmissionOrStore', 'rejectedTrustedAdmissionNeverReachesStore', 'authenticatedReadDoesNotAuthorizeMeaningfulActivity', 'malformedTrustedContextsFailWithoutDatabaseAccess', 'expiredFutureOrOverlongAccessFactsFailClosed', 'accessExpiryIsRecheckedAfterWaitingForLocks', 'crossAccountSessionSubstitutionFailsBeforeAccountDisclosure', 'missingPersistedSessionFailsClosed', 'staleTrustedOrPersistedAuthorizationVersionFailsClosed', 'revokedSessionFailsClosed', 'exactIdleOrAbsoluteExpiryCannotBeExtended', 'disabledPendingAndUnverifiedAccountsFailClosed', 'inactiveRealmOrUnsupportedGrantContextFailsClosed', 'meaningfulActivityIsCappedByAbsoluteDeadline', 'backwardClockCannotAdvanceOrRewindActivity', 'activityPersistenceFailureIsPropagatedForTransactionRollback', 'currentSessionBoundaryExposesNoClientIdentityActivityFlagOrSecrets']
REQUIRED[IDENTITY_CURRENT_SESSION_UNIT] = IDENTITY_CURRENT_SESSION_UNIT_REQUIRED
IDENTITY_CURRENT_SESSION_PG_REQUIRED = ['currentSessionMeReturnsApprovedAccountWithoutExtendingIdle', 'currentSessionActivityUpdatesOnlyOwnedIdleFields', 'currentSessionAccountAndRealmSubstitutionFailClosed', 'currentSessionExpiredAccessCannotReadOrRecordActivity', 'currentSessionStaleVersionAndDisabledAccountDenyWithoutMutation', 'currentSessionPendingAccountCannotUseOldSession', 'currentSessionExactIdleAbsoluteAndRevocationDenyWithoutMutation', 'currentSessionInactiveRealmAndExternalGrantsFailClosed', 'currentSessionActivityNeverExtendsAbsoluteDeadline', 'currentSessionActivityWriteFailureRollsBackAllState', 'currentSessionOwnedBoundaryRejectsAmbientReadAndActivity', 'currentSessionWaitingActivityObservesConcurrentRevocation', 'currentSessionWaitingMeObservesConcurrentRealmDeactivation', 'currentSessionConcurrentActivityCannotRewindIdle']
REQUIRED[IDENTITY_GRANTS] += IDENTITY_CURRENT_SESSION_PG_REQUIRED
IDENTITY_ADMIN_UNIT = BASE + 'identity.internal.application.IdentityAdministrationTests'
IDENTITY_ADMIN_UNIT_REQUIRED = ['accountReadReturnsOnlyAcceptedViewWithoutActivityWrites', 'unknownAndUnmanagedTargetHaveSameSafeDenial', 'trustedSubjectMustMatchAuthoritativeSessionOwner', 'expiredAccessFactsCannotReachPersistence', 'waitingForLocksRechecksAccessExpiry', 'disabledActorCannotUseAdministrativeOperations', 'staleAuthorizationVersionAndRevocationDeny', 'inactiveRealmHasOperationAppropriateSafeDenial', 'mixedActorScopesNeverAcquireNewAuthority', 'missingAdmissionAndShortRetentionCannotCompose', 'authorizationPrecedesMalformedMutationMetadata', 'roleAndScopeCatalogExposeOnlyApprovedPair', 'paginationRequestsFilteredLimitPlusOneAndNoTotal', 'pageDefaultsAreBoundedAndEmptyHasNoCursor', 'invalidPageLimitsFailWithoutListing', 'invalidCursorCannotBypassAuthorization', 'cursorBindsActorRealmButNeverGrantsAuthority', 'disableUsesDomainTransitionAndAtomicRevocationPorts', 'pendingDisableDoesNotActivateAccount', 'reactivateVerifiedDisabledAccountWithoutRestoringSessions', 'disabledPendingCannotReactivate', 'selfDisableRemainsForbidden', 'lastAdministratorDomainGuardIsRetained', 'staleVersionFailsBeforeMutation', 'exactReceiptReplayPrecedesStaleVersionWithoutRepeatWrites', 'changedPayloadConflictsOnSameOperationKey', 'auditFailurePropagatesForOwnedTransactionRollback', 'missingIssuerStopsResendBeforeAllWrites', 'activeOrDisabledPendingCannotReceiveResend', 'resendInvalidatesOldProofBeforeProtectedReplacement', 'resendReplayDoesNotGenerateAnotherProof', 'accessExpiryDuringCryptoPreparationAbortsBeforeWrites', 'rejectedTrustedAdmissionCannotListOrMutate', 'publicBoundaryHasNoCredentialOrClientPrincipalFields', 'expiryDuringEmptyQueryCannotReturnAnAuthorizedPage', 'listingAuthorityLookupFailureHasAcceptedSafeCode']
REQUIRED[IDENTITY_ADMIN_UNIT] = IDENTITY_ADMIN_UNIT_REQUIRED
IDENTITY_ADMIN_PG_REQUIRED = ['adminReadFiltersWholeTargetAndDoesNotWriteActivity', 'adminCatalogsExposeOnlyCurrentRegisteredIdentityPair', 'adminPaginationFiltersUnauthorizedRowsBeforeLimit', 'adminCursorCannotBeTransferredBetweenActors', 'adminRevokedStaleAndExpiredSessionsCannotReadOrMutate', 'adminInactiveRealmAndMixedActorRemainDefaultDeny', 'adminDisableAtomicallyRevokesTargetAndPreservesActor', 'adminPendingDisablePreservesUnverifiedCredentialState', 'adminReactivationNeverRestoresOldSessionsOrProofs', 'adminDisabledPendingCannotBeReactivated', 'adminSelfDisableDeniedWithoutAnyMutation', 'adminCurrentAuthorityIsRequiredBeforeReceiptReplay', 'adminExactLifecycleReplayHasNoSecondEffect', 'adminLifecycleChangedPayloadConflictsBeforeStaleVersion', 'adminOperationsUseSeparateReceiptNamespaces', 'adminDisableAuditFailureRollsBackAllState', 'adminDisableReceiptFailureRollsBackAllState', 'adminDisableStateWriteFailureRollsBackAllState', 'adminDisableRevocationFailureRollsBackAllState', 'adminAmbientCallerTransactionsCannotOwnResults', 'adminOppositeDisableConcurrencyKeepsOneActiveAdministrator', 'adminConcurrentSameKeyHasOneLifecycleEffect', 'adminWaitingMutationObservesConcurrentRealmDeactivation', 'adminResendQueuesProtectedReplacementAndKeepsPending', 'adminResendReplayAndConflictNeverRegenerateMaterial', 'adminResendProofFailureRollsBackPriorRevocation', 'adminResendOutboxFailureRollsBackAllState', 'adminResendAuditFailureRollsBackAllState', 'adminResendReceiptFailureRollsBackAllState', 'adminConcurrentResendKeyCreatesOneReplacement', 'adminResendRejectsActiveAndDisabledPendingAccounts', 'adminMissingCryptoFailsBeforeProofOrAccountMutation', 'adminUnsupportedTargetScopesRemainDeniedForAllCommands', 'adminConcurrentConflictingKeysNeverRepeatLifecycleEffect']
REQUIRED[IDENTITY_GRANTS] += IDENTITY_ADMIN_PG_REQUIRED
IDENTITY_HTTP_UNIT = BASE + 'identity.internal.web.ProductionIdentitySecurityTests'
IDENTITY_HTTP_UNIT_REQUIRED = ['validRs256CarriesExactProductionClaims', 'issuerIsSeparateFromDemo', 'audienceIsExactAndSingle', 'noneAlgorithmRejected', 'symmetricAlgorithmConfusionRejected', 'differentRsaAlgorithmRejected', 'unknownKidRejected', 'missingKidRejected', 'wrongSignatureRejected', 'unexpectedHeaderRejected', 'nonJwtTypeRejected', 'exactExpiryIsExclusive', 'futureIssuanceAndNotBeforeRejected', 'lifetimeAboveFifteenMinutesRejected', 'allRequiredClaimsEnforced', 'staleRoleClaimsCannotBecomeAuthority', 'invalidSubjectSessionAndVersionRejected', 'duplicateClaimsAndMalformedEncodingRejected', 'retiredVerificationKeyWorksWithNewSigningKey', 'emergencyKeyRemovalDeniesCompromisedKey', 'mismatchedPrivateKeyFailsBeforeUse', 'missingAndWeakKeysHaveSafeConfigurationFailure', 'signingNeverExtendsApplicationDeadlines', 'admissionWithoutVerifiedRequestFailsClosed', 'numericDateUsesOnlyIdenticalPersistedIssuingSecond', 'requestIdAndActivityFlagAreNeverAuthority', 'admissionIsClearedOnFailureAndNeverInheritedByThread', 'bearerReadReturnsNoStoreAndEtagWithoutTokenEcho', 'unknownRevokedOrStaleAuthoritativeSessionDenied', 'unsignedAccountAndCookieCannotAuthenticate', 'forwardedHeadersNeverTurnHttpIntoTrustedTls', 'nullCrossOriginAndDuplicateOriginDenied', 'duplicateBearerAndQueryTokensDenied', 'mutatingRoutesCannotBypassDeferredCsrfAndLimiter', 'objectAuthorityDenialMasksExistenceAndEtag', 'malformedIdentifiersHaveOnlySafeValidationErrors', 'configurationRejectsDemoProfileAndMissingKeyMaterial', 'mutationAuthorityPrecedesPreconditionDisclosure', 'mutationPreconditionsAndPayloadsRemainStrict', 'selfManagementCannotReachPreconditionsOrMutation', 'completedMutationAttestsActivityAfterApplicationSuccess', 'receiptReplayDoesNotQualifyAsMeaningfulActivity', 'grantWireUsesVerifiedSessionAndAcceptedFieldsOnly']
REQUIRED[IDENTITY_HTTP_UNIT] = IDENTITY_HTTP_UNIT_REQUIRED
IDENTITY_HTTP_PG_REQUIRED = ['httpReadValidRs256UsesRealCurrentStateWithoutIdleWrites', 'httpReadIntegerJwtDatesResolveOnlyOwnedMicrosecondSession', 'httpReadAlreadySignedTokenRejectsRevocation', 'httpReadAlreadySignedTokenRejectsChangedAuthVersion', 'httpReadDisabledAndUnverifiedAccountsReject', 'httpReadInactiveRealmAndMixedActorReject', 'httpReadSessionIdleAndAbsoluteExpiryRejectBeforeDisclosure', 'httpReadForeignAndUnknownTargetsHaveSameMaskedContract', 'httpReadListingsRolesAndScopesKeepWholeTargetIsolation', 'httpReadWrongSessionOwnerFailsBeforeAuthoritativeView', 'httpReadFullChainRejectsPostAndAmbientTransaction', 'httpReadWaitingForLockObservesConcurrentRevocation', 'httpReadBearerDisableAndReplayKeepAtomicApplicationEffects', 'httpReadBearerReactivationDoesNotRestoreTargetSessions', 'httpReadGrantReplacementRequiresAuthoritativeWholeTarget', 'httpReadMutationFailuresNeverRecordActivityOrPartialCommit', 'httpReadMutationConflictAndStaleVersionHaveAcceptedCodes', 'httpReadConcurrentSameKeyMutationHasOneEffect']
REQUIRED[IDENTITY_GRANTS] += IDENTITY_HTTP_PG_REQUIRED
IDENTITY_AUTH_UNIT = BASE + "identity.internal.web.ProductionAuthenticationHttpTests"
IDENTITY_AUTH_UNIT_REQUIRED = ['csrfUsesOnlyChallengeAndSecureCookie', 'loginIssuesAcceptedAccessBodyAndTwoHostOnlyCookies', 'insecureTransportCannotBeUpgradedByForwardedHeaders', 'missingPostOriginRejectedBeforeCredentials', 'crossOriginAndDuplicateOriginsRejected', 'csrfGetWithoutOriginIsSameOriginReadableOnly', 'missingAndDuplicateCsrfHeadersReject', 'duplicateCookiesCannotSelectAnAlternativeCredential', 'csrfStoreDenialPreventsQuotaAndAuthentication', 'invalidJsonAndUnknownFieldsHaveSafeValidationError', 'loginDoesNotNormalizeUsernameOrPassword', 'oversizeAndWrongMediaTypeRejectedBeforeAuthentication', 'invalidCredentialsFinalizeOnlyFailedAccountReservation', 'successfulLoginReleasesOnlyItsOwnAccountReservation', 'exhaustedQuotaIs429WithRetryAfter', 'unavailableQuotaIs503Never429OrAuthentication', 'finalizationFailureNeverPublishesCredentials', 'refreshReplacesCookieWithoutRebindingCsrfOrIdle', 'refreshReplayHasStable401WithoutSuccessCookies', 'logoutClearsRefreshOnlyAfterConfirmedRevocation', 'failedLogoutIs503WithoutClaimingRevocation', 'csrfStorageFailureIs503', 'admissionWithoutVerifiedScopeFailsClosed', 'admissionChecksRequestAndFamilyBeforeRefreshQuota', 'forwardedIpCannotChangeLimiterSubject', 'missingAndZeroLimiterKeyFailConfiguration', 'limiterIdentifiersAreDedicatedHmacAndPurposeSeparated', 'allSixPoliciesKeepExactApprovedLimits', 'refreshStorageFailureIs503WithoutCredentialReplacement']
REQUIRED[IDENTITY_AUTH_UNIT] = IDENTITY_AUTH_UNIT_REQUIRED
IDENTITY_AUTH_PG_REQUIRED = ['authRateAllSixThresholdsAreEnforcedByPostgres', 'authRateSuccessfulLoginDoesNotConsumeFailedAccountBudget', 'authRateSuccessNeverErasesConcurrentFailedReservations', 'authRateMultiDimensionExhaustionIsAtomic', 'authRateIndependentInstancesAndConcurrentReservationsCannotExceedFive', 'authRateReversedDimensionOrderHasOneDeterministicLockOrder', 'authRateExpiredLeaseRemainsConservativelyCounted', 'authRateExpiredLeaseCannotReleaseQuotaOrIssueSuccess', 'authRateRollingWindowExpiryRestoresAdmissionWithoutFixedBoundaryBurst', 'authRateBusinessRollbackCannotUndoCommittedAccounting', 'authRateRuntimeHasOnlyIntendedDmlAndNoOwnerDdl', 'authRateStorageFailureNeverProducesReservation', 'authRateRetentionRemovesOnlyExpiredOwnedRows', 'authRateStoredIdentifiersAreHmacNotPlainSubjects', 'authRateForwardV6PreservesEarlierMigrationChecksumsAndData', 'authBrowserBindingRejectsWrongFamilyRevocationAndExpiry', 'authBrowserPreauthCannotBecomeSessionFamilyAuthority', 'authHttpLoginRefreshAndLogoutUseRealApplicationAndFilterChain', 'authHttpRefreshReplayCommitsFamilyRevocation', 'authHttpRepeatedLogoutUsesFreshPreauthWithoutRestoringSessions', 'authHttpWrongPasswordExhaustsFiveFailuresWithGenericResponses', 'authHttpDisabledAccountAndInactiveRealmNeverIssueCredentials', 'authHttpCsrfCannotCrossFamiliesOrBypassOrigin', 'authHttpPollingAndRefreshNeverExtendSessionIdle', 'authHttpChangedAuthVersionRejectsRefreshAndAccess', 'authHttpAuditFailureRollsBackLoginButKeepsLimiterReservation', 'authHttpConcurrentRefreshHasOneRotationAndDurableReplay', 'authHttpLimiterFailureIs503BeforeSessionCreation', 'authRateRowContentionTimesOutWithoutPermissiveFallback', 'authHttpRefreshEnforcesThirtyPerSessionWithoutIdleExtension', 'authRateDatabaseConstraintsRejectBypassStatesAndInvalidDurations']
REQUIRED[IDENTITY_GRANTS] += IDENTITY_AUTH_PG_REQUIRED
PG = BASE + 'demo.PostgresFoundationTests'
PG_ONLY = {PG, BASE + 'demo.PostgresHealthSafetyTests'}
FOUNDATION_ONLY = {BASE + 'demo.FoundationDependencyTests'}
# Spec003 source-reviewed exact inventory. Existing methods/skips/cleanup rules retained.
CUSTOMER_ADMISSION_UNIT_REQUIRED = {'identity.internal.application.CustomerSessionApplicationTests': ['verifiedCustomerWithNoSystemOrMerchantGrantCanOpenOwnSession', 'emailLongerThanLegacyUsernameLimitUsesCustomerContract', 'systemLoginRetainsItsExactUsernameLimit', 'phoneAndWhitespaceCannotEstablishCustomerIdentifier', 'exactEmailDoesNotCaseFoldTrimOrNormalize', 'identifierAndCredentialDiagnosticsAreRedacted', 'staleOrMissingDerivedIdentifierDeniesEvenActiveAccount', 'unknownCustomerStillComparesPasswordWithoutCreatingAccount', 'disabledIdentityAlwaysDeniesCustomerSession', 'customerStoreRejectsAmbientPhysicalTransaction', 'customerStoreRejectsAmbientSynchronization', 'customerStoreRejectsPreboundCallerResources'], 'identity.internal.application.CustomerAdmissionTests': ['callbackGetsOnlyCurrentSubjectInsideOwnedTransaction', 'suppliedOrCapturedContextCannotBecomeAuthority', 'callbackCannotReenterOrReuseContextOnAnotherThread', 'missingRequestEvidenceDeniesBeforeDatabaseOrBusinessWork', 'invalidSystemOrDemoTokenCannotReachDatabase', 'staleIdentifierAndRevokedSessionDenyBeforeBusinessWork', 'staleAccountVersionDeniesEvenSignedUnexpiredToken', 'substitutedSessionAccountCannotEstablishAuthority', 'expiryDuringCallbackRejectsTransactionBeforeCommit', 'csrfRevocationDuringCallbackRejectsFinalDecision', 'readOrReceiptDoesNotExtendIdle', 'meaningfulNewCommandUpdatesActivityOnlyInSecondOwnedTransaction', 'businessFailureClearsContextAndNeverUpdatesIdle', 'nullBindingHasNoPermissiveDefault', 'subjectAndClaimDiagnosticsDoNotExposeEmailOrAccessValue']}
CUSTOMER_ADMISSION_UNIT_REQUIRED.update({'identity.internal.application.CustomerEnrollmentTests': ['enrollmentCannotHoldPlaintextPasswordOrInvalidPendingState', 'consumingEnrollmentDestroysProtectedMaterialAndCannotReplay', 'exactDeadlineAndFutureTimeDenyActivation', 'resendPreservesIdentityAndCredentialButRenewsProofWindow', 'expiryDestroysProtectedMaterialAndPreservesHistoricalEnrollment', 'enrollmentAndCommandsNeverExposeCredentialsOrContactInDiagnostics', 'applicationHasNoPermissiveAdmissionOrProtectionDefault'], 'identity.internal.infrastructure.CustomerProofProtectionTests': ['purposeDeadlinesAndRequiredBindingsAreExact', 'invalidPartialSessionAndUnscopedOrganizationAreRejected', 'consumptionRequiresEveryCurrentBindingAndCannotReplay', 'futureExpiryConsumedAndRevokedProofsAreUnavailable', 'issuanceEncryptsDistinctCanonicalHighEntropyPossessionTokens', 'verifierBindsLocatorSubjectPurposeTimeSessionAndVersion', 'tamperingDestinationAndEitherKeyIdCannotDecrypt', 'exactExpiryAndConsumedProofDenyDecryptionAndMatching', 'retainedRotationKeysWorkWithoutReinterpretingTheirIdentifiers', 'malformedMissingAndNonCanonicalPossessionInputsFailClosed', 'consentAndReauthenticationCannotBecomeEmailPossessionProofs', 'invalidWeakMissingAndCrossPurposeSharedKeysDenyStartup', 'requestFingerprintsAreKeyedOperationBoundAndLengthDelimited', 'protectedBuffersAreDefensiveClosedAndDiagnosticsRedacted', 'passwordMaterialUsesAcceptedPolicyAndBcryptWithoutRawPersistence', 'deliveryRecipientIsSeparatelyEncryptedAndBoundToProofAndKeys']})
CUSTOMER_ADMISSION_UNIT_REQUIRED.update({'identity.internal.ProductionCustomerConfigurationTests': ['customerProfileCannotActivateWithoutIdentityPostgresAndSandbox', 'sandboxProfileDoesNotNeedOrGenerateCredentialsUntilExplicitRuntimeAssembly', 'sharedIssuerAudienceOrAnyRetainedSystemKeyCannotEnterCustomerTrustRing', 'missingCurrentPrivateKeyOrSystemTrustContextFailsClosed', 'actualRs256TokensCannotCrossPurposeEvenForTheSameAccountAndSession'], 'identity.internal.application.CustomerDeliveryTests': ['leaseIsBoundedAndCannotBeClaimedTwiceWhileLive', 'exactLeaseDeadlineRejectsOldWorkerAndAllowsFencedReclaim', 'leaseNeverOutlivesProofAndExactProofExpiryDeniesCompletion', 'providerAcceptanceIsTerminalWithoutBecomingDelivered', 'transientRetryBackoffStopsAtFiveAttempts', 'retryCannotCrossProofExpiryOrBecomeAnUnboundedLease', 'permanentFailureAndKeyOutageRemainDifferentAuditableStates', 'fifthCrashedAttemptCannotBeReclaimedForever'], 'identity.internal.infrastructure.SmtpCustomerDeliveryTests': ['loopbackSmtpActuallyReceivesPurposeBoundFragmentWithoutClaimingDelivery', 'realStarttlsChecksApprovedCertificateAndAuthenticatesBeforeSending', 'realImplicitTlsUsesApprovedCertificateAndHasNoPlaintextFallback', 'missingStarttlsIsBlockedBeforeAuthEnvelopeOrProofBody', 'untrustedCertificateFailsBeforeAuthAndRecipientDisclosure', 'permanentAndTransientSmtpRejectionsAreDistinctAndDoNotClaimAcceptance', 'retryRetainsStableMessageIdRatherThanIssuingAnotherProof', 'unsafeWireLoggingBlocksBeforeConnectingOrDecryptedBodyEmission', 'insecureOrUnapprovedSmtpConfigurationCannotEnableProductionFallback'], 'identity.internal.web.CustomerHttpSecurityTests': ['customerCsrfHasExactChallengeAndOnlyCustomerCookie', 'emailLoginUsesExactCustomerBodyCookiesAndIndependentQuotas', 'legacyUsernameBodyAndSystemCookiesDoNotBecomeCustomerCredentials', 'refreshUsesCustomerSessionQuotaAndRetainsAcceptedRotationProtocol', 'enrollmentUsesServerCsrfBindingAndIgnoresForwardedClientAddress', 'insecureMissingDuplicateAndForeignOriginsDenyBeforeApplication', 'missingDuplicateCsrfAndCookiesCannotChooseAlternativeBinding', 'malformedUnknownDuplicateAndOversizedBodiesNeverReachEnrollment', 'missingAndMalformedIdempotencyKeysDoNotCreateEffect', 'quotaOutageAndExhaustionDoNotPublishAcceptance', 'preauthScopeCannotBeForgedCapturedReenteredOrUsedOnAnotherThread', 'finalPreauthRecheckRejectsRevokedOrSubstitutedCsrfBinding', 'protectedRequestRequiresLiveSameRequestSessionAndMutationCsrf', 'customerPoliciesHaveExactLimitsAndDistinctLoginReservationSemantics', 'customerOriginConfigurationHasNoHttpWildcardOrPathFallback']})
CUSTOMER_ADMISSION_UNIT_REQUIRED['identity.internal.application.CustomerRecoveryTests'] = ['liveRecoveryHasNoSessionButMustBindCurrentSecurityVersion', 'resetPreservesExactUsernameGrantsAndEligibilityWhileAdvancingBothVersions', 'staleProofSecurityVersionAndWrongAccountVersionDenyReset', 'enrollmentAnotherSubjectAndConsumedProofCannotResetCredential', 'disabledOrUnverifiedAccountCannotRecoverEvenWithProof', 'exactFifteenMinuteDeadlineAndFutureIssuanceDenyReset', 'acceptedPasswordPolicyAndVersionExhaustionHaveNoMutablePartialState', 'closedUnboundHistoricalProofStaysReadableButNeverUsable']
CUSTOMER_ADMISSION_UNIT_REQUIRED['identity.internal.web.CustomerHttpSecurityTests'] += ['recoveryHttpBindsOnlyEmailAndDedicatedRequestQuotas', 'recoveryConfirmationUsesExactInputAndClearsRefreshOnlyAfterCommit', 'recoveryRejectsActorDestinationAndDuplicateProofFieldInjection', 'recoveryFailureNeverClearsCookiesOrFabricatesCredentialChange']
CUSTOMER_ADMISSION_UNIT_REQUIRED.update({'merchant.internal.application.CustomerProfileTests': ['uninitializedSelfProfileIsReadOnlyAndDoesNotCreateTenantOrActivity', 'businessEditDoesNotMutateSecuritySubjectAndUsesVersionedReceipt', 'replayReturnsOriginalSnapshotAfterLaterEditWithoutAuditOrIdleExtension', 'changedBodyOrOriginalVersionCannotReuseCommittedKey', 'staleVersionCannotWriteHistoryAuditOrReceipt', 'invalidContactLanguageAndDisplayCannotPersistOrBecomeAuthority', 'revokedOrConstructedContextCannotReadOrMutateBusinessProfile', 'profileAndCommandDiagnosticsDoNotExposePersonalContact', 'optionalContactsCanBeRemovedWithoutChangingImmutableAccountBinding'], 'merchant.internal.infrastructure.MerchantFingerprintTests': ['exactFieldsNullAndOperationVersionTargetAreCryptographicallyBound', 'retainedKeyRotationPreservesExactRetryAndClonesCallerMaterial', 'missingWeakZeroAndUnknownReceiptKeysFailClosed', 'profileStoreCannotOpenAnIndependentOrUnboundBusinessTransaction']})
CUSTOMER_ADMISSION_UNIT_REQUIRED['merchant.internal.application.CustomerProfileTests'] += ['scopedReceiptReadReportsOriginalCommittedVersionWithoutContactOrActivity']
CUSTOMER_ADMISSION_UNIT_REQUIRED['identity.internal.application.CustomerReauthenticationTests'] = ['reauthenticationUsesOnlyCurrentSubjectAndExactFifteenMinuteSessionBinding', 'wrongPasswordOrDifferentEmailCannotChooseAnotherActorAndConsumesAttempt', 'sameKeyReturnsOriginalExpiredOrConsumedMetadataWithoutRenewingAuthority', 'sameKeyChangedPasswordOrEmailConflictsBeforeReissuingProof', 'consumeRequiresCurrentContextAndCannotUseCapturedOrConstructedAuthority', 'consumptionIsSingleUseAndBoundToCurrentSessionVersionPurposeAndDeadline', 'quotaOrCurrentAdmissionFailureCannotIssueProofOrReleaseSuccessfulAttempt', 'malformedCommandsAreRejectedBeforeAttemptOrPersistenceAndDiagnosticsAreRedacted', 'reauthenticationPersistenceCannotOpenAnUnownedOrUnboundTransaction']
CUSTOMER_ADMISSION_UNIT_REQUIRED['identity.internal.application.CustomerAdmissionTests'] += ['earliestProofDeadlineCannotBeExtendedAndIsCheckedAfterBusinessWork']
CUSTOMER_ADMISSION_UNIT_REQUIRED['merchant.internal.infrastructure.PrivateEvidenceBlobTests'] = ['privateQuarantineRoundTripHasServerKeyExactDigestAndDefensiveContent', 'fiveMiBBoundaryIsExactAndOversizeOrEmptyNeverLeavesPartialBlob', 'failedOrNonProgressingInputCleansOnlyItsOwnPartialFile', 'wrongDigestLengthMissingOrChangedBytesAlwaysDenyRead', 'replacementGetsFreshRandomKeyAndNeverOverwritesPriorBytes', 'publicRelativeOrMissingParentRootCannotBeConfigured', 'insecureExistingPermissionsAreRejectedWithoutRepairOrContentLoss', 'nonRegularObjectsAndPosixLinksCannotBeReadAsEvidence', 'closedContentAndInvalidMetadataCannotBecomePathsOrAuthority', 'privateRootIdentitySurvivesRestartButTamperingFailsClosed']
CUSTOMER_ADMISSION_UNIT_REQUIRED['identity.internal.application.CustomerOwnerConsentTests'] = ['consentUsesCurrentHumanAndConsumesRecentProofBeforeAnyWrite', 'sameKeyReturnsOriginalExpiredOutcomeWithoutRenewingOrConsumingAgain', 'changedOrganizationOrRecentProofCannotReuseCommittedKey', 'changedSessionVersionOrProofPurposeCannotBeReplayedAsConsent', 'unavailableExpiredOrForeignRecentProofPreventsEveryConsentWrite', 'mandatoryConsentAuditFailureCannotReturnSuccessfulOutcome', 'missingCommandBindingsFailBeforeRequestOrPersistence', 'revokedCurrentAdmissionCannotIssueConsentFromPreviouslyCapturedSubject', 'consentStoreRequiresExactBoundDataSourceAndDiagnosticsStayRedacted']
CUSTOMER_ADMISSION_UNIT_REQUIRED['merchant.internal.application.MerchantApplicationTests'] = ['emptyAndPartialDraftsBindOnlyTheCurrentApplicantWithoutMerchantAuthority', 'retriesReturnOriginalPrivateSnapshotsAfterLaterEditsWithoutRepeatedActivity', 'changedPayloadTargetOrOriginalVersionCannotReuseACommittedKey', 'foreignAndUnknownTargetsDenyBeforeVersionDisclosureAndCannotReadReceipts', 'staleWritesAndMandatoryAuditFailureCannotPublishSuccessOrActivity', 'currentAdmissionIsRequiredForReadsMutationReplayAndReceipt', 'exactPartialSchemaRejectsInvalidFieldsAndNeverTreatsReferencesAsProof', 'sandboxBusinessKeysNormalizeOnlyReviewedBusinessFieldsAndLockBeforeWrite', 'scopedPagingAndReceiptReadsHaveNoGlobalTotalsOrIdleWrites', 'sensitiveDraftDiagnosticsAreRedactedAndPersistenceRequiresExactOwnedTransaction']
CUSTOMER_ADMISSION_UNIT_REQUIRED['identity.internal.application.CustomerEnrollmentTests'] += ['onlyCanonicalUnverifiedInternationalPhoneCanEnterEnrollment']
CUSTOMER_ADMISSION_UNIT_REQUIRED['identity.internal.web.CustomerHttpSecurityTests'] += ['legacyEnrollmentBodyRemainsAcceptedWithoutInventingVerifiedPhone']
CUSTOMER_ADMISSION_UNIT_REQUIRED['platform.internal.infrastructure.PublicMediaStoreTests'] = ['localStoreServesOnlyAllowlistedAssetAndRejectsSymlink', 's3StoreUsesOnlyPublicPrefixAndRejectsUnexpectedMetadata']
CUSTOMER_ADMISSION_UNIT_REQUIRED['platform.internal.infrastructure.S3DevelopmentSmokeTests'] = ['syntheticProbeUsesExclusiveSmokePrefixVerifiesPrivateAccessAndDeletesOnlyItsOwnKey']
CUSTOMER_ADMISSION_UNIT_REQUIRED['identity.internal.infrastructure.SmtpCustomerDeliveryTests'] += ['verificationAndRecoveryUseDistinctVietnameseMessagesAndExactFrontendRoutes']
CUSTOMER_ADMISSION_UNIT_REQUIRED['orders.internal.domain.ShippingPreparationTests'] = ['normalizesIndependentSnapshotsWithoutClaimingServiceEligibility', 'rejectsInvalidIntegersContactsAndParcelCount', 'preparationValidationDoesNotActivateCandidateCommercialLimits']
CUSTOMER_ADMISSION_UNIT_REQUIRED['pricing.internal.domain.RoadTariffCalculationTests'] = ['calculatesApprovedPerParcelFeesFromVersionedRulesWithExactUnits', 'enforcesEveryApprovedBoundaryWithoutImplyingPayment']
CUSTOMER_ADMISSION_UNIT_REQUIRED['pricing.internal.application.PilotQuoteSnapshotTests'] = [
    'personalCodKeepsFreightAndRequiresSameActivePolicyAtBooking',
    'laterTariffAffectsNewQuotesWhileIssuedQuoteKeepsPriceUntilTtl',
    'ttlRemainsExclusiveAndClockBeforeIssuanceIsDenied',
    'historicalSnapshotDoesNotBypassOwnerRevocationOrDraftVersion',
    'missingHistoricalVersionCannotBeSubstitutedWithCurrentVersion',
    'tamperedMoneyLinesTaxTtlAndRouteClassificationFailHistoricalValidation',
]
CUSTOMER_ADMISSION_UNIT_REQUIRED['pricing.internal.application.TariffPublicationApplicationTests'] = [
    'roadServicesKeepScopeAndPreviewFiveHundredGramBoundaries',
    'draftAndPreviewReuseServerPolicyWithoutIssuingQuoteOrPublication',
    'globalTariffRequiresEveryAffectedScopeAndPublishCapability',
    'currentAuthorityPrecedesMalformedInputAndResourceExistence',
    'explicitActivationAndLocalTestEnvironmentAreMandatory',
    'draftUpdateUsesOriginalVersionAndKeepsPolicyAndCreationHistory',
    'publicationAppendsOnceAndReceiptBindsOperationTargetAndOriginalVersion',
    'replayRequiresCurrentExactAuthorityAndActorBoundKey',
    'invalidMoneyBackdatingAndSubMicrosecondDatesHaveNoEffects',
    'utcEffectivityBoundaryAndDuplicatePublicationDateFailClosed',
    'missingPhysicalTransactionAndCanonicalCatalogDriftDenyBeforeWrites',
    'publishedDraftCannotBeChangedOrRepublishedWithAnotherKey',
    'protectedPreviewRequiresAuditAndCannotExtendIdle',
    'storageFailureAndFinalRevocationNeverReturnSuccessfulMutation',
    'previewResolvesCanonicalClassificationAndRejectsForeignOrExcessParcels',
]
CUSTOMER_ADMISSION_UNIT_REQUIRED['orders.internal.infrastructure.PilotLabelTests'] = ['bookedMultiParcelLabelsRenderVietnameseAndDecodeStableUniqueCode128', 'labelBarcodeParserRejectsNonCanonicalAndCredentialOrPathPayloads']
CUSTOMER_ADMISSION_UNIT_REQUIRED['pricing.internal.domain.RoadPilotCandidateTests'] = ['roundsEachParcelAtFiveHundredGramBoundary', 'dimensionalWeightUsesExactIntegerUnitsAndPerParcelSum', 'rejectsUnsupportedSizeGirthWeightAndParcelCount']
CUSTOMER_ADMISSION_UNIT_REQUIRED['merchant.internal.domain.CustomerAddressTests'] = ['domesticContactNormalizesWithoutBecomingIdentityCredential', 'invalidPhonesControlCharactersAndUnknownCountryFailBeforePersistence', 'archivePreservesBindingAndHistoryVersionButRemovesDefault', 'snapshotsAndQueriesNeverPrintPrivateContact']
CUSTOMER_ADMISSION_UNIT_REQUIRED['merchant.internal.infrastructure.MerchantFingerprintTests'] += ['addressCreateAllowsZeroVersionOnlyForApprovedCreationOperations']
CUSTOMER_ADMISSION_UNIT_REQUIRED['notifications.internal.application.PersonalAnalyticsTests'] = ['distinctShipmentParcelAndUnpaidTotalsReconcileWithoutCollectedRevenue', 'emptyCohortIsRealZeroWithNoPreviousDenominator', 'timezoneBoundsAndPartialComparisonHaveEqualElapsedPeriods', 'currentStatusRouteDayAndWeightFiltersUseTheSameContributingCohort', 'moneyRemainsExactBeyondJavascriptAndLongSumRanges', 'stableSortPaginationAndLiteralCodeSearchNeverChangeAggregateDefinitions', 'malformedSelectorsAndUnsupportedBusinessContextFailClosed', 'missingFinanceSourceAndDuplicateShipmentCannotBecomeZeroOrDoubleCount', 'rangeLimitAndDisabledEnvironmentNeverTruncateOrQueryAsSuccess', 'weeklyMonthlyAndNoComparisonRetainReconciledSourceCounts']
CUSTOMER_ADMISSION_UNIT_REQUIRED['orders.internal.infrastructure.BusinessManagementFiltersTests'] = ['managementRequiresExactViewAndKnownFields', 'datePairUsesVietnamMidnightAndExactExclusiveBoundary', 'maximum366DayWindowDoesNotBecome367', 'paginationAndSortAreNumericAndAllowlisted', 'onlyApprovedRoutesAndCapabilitiesAreQueryable', 'uuidFiltersAndTextCannotContainHiddenControlOrOwnerInjection', 'exportsAreUnpagedBoundedDistinctSelectionsAndPiiIsExplicit', 'literalSearchEscapingAndOrderingNeverTrustSqlExpressions']
CUSTOMER_ADMISSION_UNIT_REQUIRED['notifications.internal.application.BusinessReportingTests'] = ['wholeCohortKeepsShipmentParcelWeightFeesAndInternalGrainsDistinct', 'financialPermissionAbsenceIsNullAndCannotBecomeAZeroOrFinanceReport', 'emptySupportedCohortHasZeroBucketsButUnsupportedMetricsHaveNoNumbers', 'vietnamMidnightAndMondayWeekBoundariesRemainDistinct', 'quarterYearAndClippedTodayUseRealCalendarBoundaries', 'moneyRemainsExactBeyondLongAndJavascriptAggregationRanges', 'financePaginationNeverRedefinesSummaryOrDimensionCohort', 'malformedUnknownSelectorAndOversizedPeriodAreRejected', 'sourceChannelSentinelCannotCollideWithLiteralUnboundCode', 'reportExportsHaveNoContactsAndForbiddenMoneyCellsAreEmpty', 'dimensionOverflowDeniesWholeReportInsteadOfTruncatingGroups']
CUSTOMER_ADMISSION_UNIT_REQUIRED['merchant.internal.domain.FacilityInputTests'] = ['normalizedContactCodeAndUnknownHoursNeverImplyCarrierService', 'sevenDaysTwoOrderedIntervalsClosingMidnightAndClosedDays', 'malformedOverlappingDuplicateAndUnsupportedHoursAreRejected', 'strictBoundariesUnicodeAndControlCharacters']
CUSTOMER_ADMISSION_UNIT_REQUIRED['orders.internal.infrastructure.MerchantHandoverRendererTests'] = ['printablePreparationListPreservesEveryActualIdentifierAcrossBoundedPages', 'everyPageRetainsSimulationAndNotCarrierAcceptanceDesignation']
# Merchant restart regression: additive exact inventory, included in existing missing/skip guard cases.
CUSTOMER_ADMISSION_UNIT_REQUIRED['merchant.internal.infrastructure.MerchantSubmissionSnapshotTests'] = [
    'newSnapshotsAreIndependentOfNestedMapInsertionOrder',
    'historicalDigestsRemainVerifiableAcrossEveryOldJvmMapOrder',
    'verificationPreservesEverySnapshotBindingAndEvidenceOrder',
]
REQUIRED.update({BASE+name:methods for name,methods in CUSTOMER_ADMISSION_UNIT_REQUIRED.items()})
CUSTOMER_RECIPIENT_PG_REQUIRED = ['customerRecipientWorkerReadsOnlyReferencedCurrentSubjectsWithoutHumanSession', 'customerRecipientWorkerSerializesCanonicalIdentityChangesAndRechecksVersion']
CUSTOMER_ADMISSION_PG_REQUIRED = ['personalManagementFiltersPageAndKpisUseOwnedCommittedSource', 'personalManagementRejectsSelectorsInvalidQueriesAndProduction', 'personalAnalyticsUsesRealPostgresOwnerCohortWithoutCollectedRevenue', 'personalAnalyticsReadsCommittedTrackingAndReconcilesStatusDrill', 'personalAnalyticsRejectsOwnerBusinessSelectorsDuplicatesAndRevokedSession', 'personalAnalyticsDisabledEnvironmentCannotExposePilotAggregates', 'customerLoginUsesIndependentVerifiedBindingWithoutSystemGrant', 'customerExactEmailAndCurrentSecurityMasterPreventStaleIndexAdmission', 'dualPurposeAccountRefreshCannotCrossCustomerAndSystemTables', 'customerRefreshReplayCommitsOnlyCustomerFamilyRevocation', 'identityVersionAndDisableInvalidateCustomerAdmissionImmediately', 'customerCsrfHashesAndFamilyBindingCannotCrossSystemStore', 'customerFinalDeadlineRollsBackStagedWritesInOwnedTransaction', 'customerMeaningfulActivityCommitsAfterBusinessAndContextCannotEscape'] + CUSTOMER_RECIPIENT_PG_REQUIRED
CUSTOMER_ADMISSION_PG_REQUIRED += ['enrollmentQueuesOnlyProtectedMaterialWithoutAccountOrGrant', 'enrollmentUniformReceiptAndChangedBindingPreventEnumerationAndDuplicates', 'verificationAtomicallyCreatesVerifiedPersonalAccountWithoutSystemAuthority', 'resendRevokesOldProofAndCiphertextBeforeCreatingFreshIntent', 'wrongFutureAndExpiredEnrollmentProofsCannotCreateAccount', 'verificationAuditFailureRollsBackAccountIndexProofAndReceipt', 'concurrentVerificationHasOneAccountAndOneSingleUseOutcome', 'enrollmentStoreRejectsCallerOwnedTransactionAndResourceBindings']
CUSTOMER_ADMISSION_PG_REQUIRED += ['customerHttpEnrollmentMailVerificationLoginRefreshLogoutUseActualChains', 'customerHttpSystemTokenAndRevokedAccountCannotBecomeCustomerAuthority', 'customerHttpRegistrationReplayAndDurableQuotaAreNotReleasedByRollback', 'customerHttpQuotaStorageOutageDeniesBeforePendingAccountOrDelivery', 'deliveryLeaseFencingKeepsExpiredWorkerFromRecordingNewLeaseOutcome', 'deliveryBoundedFailuresAndDeadlineScrubPendingSecretsWithoutDeletingHistory', 'deliveryAuditFailureRollsBackLeaseAndRealSmtpRunsOutsidePhysicalTransaction', 'missingDeliveryKeyBlocksWithoutSendingOrClaimingProviderAcceptance', 'customerPasswordQuotaReleasesOnlyItsOwnSuccessAndCannotConsumeSystemBudget', 'customerPreauthCsrfMustBeUnboundCurrentAndNeverSystemPurpose', 'enrollmentAuditRollbackCannotReleaseDurableCustomerQuota']
CUSTOMER_ADMISSION_PG_REQUIRED += ['recoveryUniformRequestsNeverUseUnverifiedDisabledStaleOrLegacyOnlyEmail', 'recoveryHttpActualMailResetsCredentialRevokesBothFamiliesAndPreservesGrants', 'recoveryWrongExpiredAndReplayedProofCannotMutateCredentialOrSessions', 'recoveryReplacementRevokesOnlyPreviousRecoveryAndNotPrivilegedInvitation', 'recoveryMandatoryAuditFailureRollsBackCredentialBothFamiliesAndProofReceipt', 'concurrentRecoveryConfirmationHasOneSecurityVersionChangeAndOneReceipt', 'recoverySecurityVersionChangeOrDisableBeforeConsumptionAlwaysDenies', 'enrollmentProofReceiptSurvivesCsrfRotationWithoutRepeatingAccountActivation', 'recoveryPersistenceRejectsConstructedDomainChangeWithoutActualHmacPossession']
CUSTOMER_ADMISSION_PG_REQUIRED += ['profileHttpReadIsSelfScopedReadOnlyWithoutMembershipOrIdleExtension', 'profileHttpUpdatePreservesIdentityAndReturnsOriginalVersionOnReceiptReplay', 'profileHttpRejectsActorAuthorityDuplicateFieldAndPreconditionInjection', 'profileAuditFailureRollsBackAggregateHistoryReceiptAndActivity', 'concurrentProfileFirstUpdateHasOneCommittedVersionAndStaleLoser', 'revokedCustomerAndSystemOnlyPrincipalCannotReadOrChangePersonalProfile']
CUSTOMER_ADMISSION_PG_REQUIRED += ['profileReceiptLookupIsCurrentSelfScopedRedactedAndNeverExtendsIdle']
CUSTOMER_ADMISSION_PG_REQUIRED += ['customerEntryBrowserUsesActualHttpsPostgresAndSmtp']
CUSTOMER_ADMISSION_PG_REQUIRED += ['reauthenticationHttpBindsCurrentSelfAndReplaysOnlyOriginalSafeOutcome', 'reauthenticationDurableQuotaAndAuditFailureCannotBeBypassedByRollback', 'reauthenticationConsumptionIsSessionBoundSingleUseAndRollsBackWithBusinessFailure', 'reauthenticationFinalProofDeadlineRollsBackConsumptionAndAudit', 'concurrentReauthenticationSameKeyCreatesOneProofReceiptAndAudit']
CUSTOMER_ADMISSION_PG_REQUIRED += ['ownerConsentHttpConsumesOnlyOwnRecentProofAndNeverGrantsBusinessAuthority', 'ownerConsentLateAuditFailureRollsBackProofConsumptionAndReceipt', 'concurrentOwnerConsentCannotConsumeTheSameRecentProofTwice', 'applicationHttpCreatesPartialDraftAndReplaysExactVersionsWithScopedPaging', 'applicationHttpDeniesForeignTargetsInjectionAndInvalidPreconditions', 'applicationBusinessKeyAndConcurrentDraftUpdatesHaveOneWinner', 'applicationAuditFailureRollsBackDraftHistoryReceiptAndActivity', 'applicationConcurrentCreationAndRevokedReceiptCannotDuplicateOrRestoreAuthority']
CUSTOMER_ADMISSION_PG_REQUIRED += ['addressHttpCrudPersistsOnlyUnverifiedSelfContacts', 'addressHttpIsolatesForeignTargetsSearchAndReceipts', 'addressHttpRejectsInvalidSchemaPreconditionsAndCredentialInjection', 'addressConcurrentDefaultsDisplaceAndInvalidateStaleForms', 'addressConcurrentUpdateAndArchiveHaveOneValidWinner', 'addressIdempotencyReplaysOriginalSnapshotsAndRejectsChangedBindings', 'addressConcurrentSameKeyCreatesOnlyOneSourceHistoryAndReceipt', 'addressAuditAndReceiptFailureRollBackDefaultReplacement', 'addressRevocationPreventsReadReplayReceiptAndMutation', 'addressStoreAndConstructedContextCannotBypassOwnedAdmission']
CUSTOMER_ADMISSION_PG_REQUIRED += ['shippingDraftCrudPersistsPreparationWithoutBookingOrPayment', 'shippingDraftIsolatesForeignReadsWritesSearchAndReceipts', 'shippingDraftConcurrentSameKeyReplaysAndConflictingInputIsRejected', 'shippingDraftConcurrentUpdateArchiveHaveOneWinner', 'shippingDraftMandatoryAuditReceiptFailuresRollBackAllChanges', 'shippingDraftRejectsInjectedAuthorityInvalidMeasuresAndStaleVersions', 'shippingDraftRevokedSessionAndPolicyGateCannotBeBypassed', 'shippingDraftDatabaseAndRuntimeCannotBypassSnapshotOwnerHistory']
CUSTOMER_ADMISSION_PG_REQUIRED += ['pilotQuoteUsesApprovedRoutesExactFeesAndImmutableFifteenMinuteSnapshot', 'pilotQuoteRejectsUnsupportedRoutesOversizeAndNonOrdinaryGoods', 'pilotBookingPersistsShipmentParcelsAndUnpaidObligationAtomically', 'pilotBookingIsolatesForeignQuoteShipmentReceiptAndObligation', 'pilotBookingSameKeyConcurrentReplaysAndChangedBindingConflicts', 'pilotBookingDifferentKeysOneDraftHasOnlyOneWinner', 'pilotExpiredQuoteCannotBookButSuccessfulBookingReplaySurvivesExpiry', 'pilotStaleDraftRequiresNewQuoteAndBookedSnapshotsStayImmutable', 'pilotFinancialAndEvidenceFailuresRollBackEveryBookingEffect', 'pilotEnvironmentAndMissingCollectionAuthorityCannotBeBypassed']
CUSTOMER_ADMISSION_PG_REQUIRED += ['stationLabelsArePrivateStableMultiParcelPdfAndDraftsNeverGetLabels', 'stationAuthorizedAllParcelAcceptancePersistsCustodyTrackingAndUnpaidAtomically', 'stationCustomerMissingRevokedWrongStationAndUnknownBarcodeAreDenied', 'stationIncompleteForeignDuplicateScansMismatchAndStaleVersionCannotAccept', 'stationSameKeyConcurrentAcceptanceReplaysAndDifferentBindingConflicts', 'stationCustodyAuditReceiptAndTrackingFaultsRollBackAcceptanceEntirely', 'stationTwoStaffRaceHasOneAcceptanceAndEveryParcelEventExactlyOnce', 'stationForeignShipmentScansAndRevocationAfterLookupCannotBecomeCustody', 'stationInactiveCapabilityInjectedAuthorityAndRuntimePrivilegeExpansionAreDenied', 'stationDisabledProductionModesAndRevokedIdentityCannotPerformAcceptance']
CUSTOMER_ADMISSION_PG_REQUIRED += ['organizationContactsLifecycleDefaultsReplayAndPrivacy', 'organizationContactsStaleImmutableReferenceAndEvidenceRollback', 'organizationContactsFacilityIsolationAndProductionDenial', 'organizationContactsConcurrentDefaultAndArchiveSerializeWithReceipts', 'organizationContactsImportPreviewCommitCreatorIsolationAndExportAudit', 'organizationContactsImportErrorsAreExplicitAndChunkConflictRollsBack', 'organizationActionsAssignedWorkerManagerReviewNoticesAndCarrierIsolation', 'organizationActionsNoticeFailureAndConcurrencyAreAtomic', 'organizationActionsPermissionRevocationAndProductionDenyMutations']
CUSTOMER_ADMISSION_PG_REQUIRED += ['businessReportsCaptureWholeOrganizationWithoutParcelOrPersonalDoubleCounting', 'businessReportsSeparateFinancialPermissionAndEmptyCohortAuthority', 'businessReportsExportHistoryIsOwnScopedAppendOnlyAndAuditFailureDeniesOutput', 'businessReportsFacilityGrantsAndPreparationComparabilityRemainExact', 'businessReportsProductionAndSuspensionNeverEnableFinanceOrCarrier']
CUSTOMER_ADMISSION_PG_REQUIRED += ['businessManagementCapturedCohortSearchAndLegacyContractRemainIsolated', 'businessManagementAssignmentIsVersionedAuditedAndNeverCarrierTracking', 'businessManagementExportIsBoundedAuditedAndPiiPermissionIsIndependent', 'businessManagementAssignmentConcurrencyAndEvidenceFailuresRollback', 'businessManagementFacilityScopeAndTargetRevocationNeverWidenAccess', 'businessManagementImportSourcesLiteralSearchAndSortUseBookedSnapshot', 'businessManagementDisabledAndProductionCannotReadExportOrAssign', 'businessManagementExportLimitNeverSilentlyTruncatesCohort']
CUSTOMER_ADMISSION_PG_REQUIRED += '''businessQuoteUsesSeparateContractExactTariffAndScopedReceipts businessBookingPersistsSharedParcelsUnpaidSnapshotAndPrivateLabels businessBookingConcurrencyAndMandatoryEvidenceRollbackAreAtomic businessQuoteRevocationExpiryStaleAndProductionFailClosed businessQuoteExpirationAndChangedPreparationCannotBeBooked businessConfirmedShippingHonorsFacilityScopeAndActorBoundReceipts businessBookingSerializesWithContractSuspension'''.split()
CUSTOMER_ADMISSION_PG_REQUIRED += '''businessWorkspaceContextsIsolateOrganizationAndNeverReusePersonalFacts businessWorkspaceOperatorReceiptsPrivilegesAndAuditRollback businessWorkspaceCurrentRevocationSuspensionAndOwnerEligibility businessWorkspaceReadSerializesWithCommittedRevocation businessWorkspaceStatementGrantRemainsOrganizationOnlyOnTest businessWorkspaceDisabledAndProductionProfilesFailClosed'''.split()
CUSTOMER_ADMISSION_PG_REQUIRED += ['merchantFacilityCrudDefaultArchiveAndReplayAreScopedAndAtomic', 'merchantFacilityValidationConcurrencyAndEvidenceFailureDoNotLeakPartialWrites', 'merchantFacilityResponsibilitiesDoNotGrantAccessAndRevocationDeniesReplay', 'merchantParcelPreparationAndHandoverRequireEveryRealParcelWithoutCarrierOrPaymentEffects', 'merchantHandoverConcurrencyFaultRollbackAndReadScopePreserveSourceSnapshots', 'merchantFacilityCurrentMemberCandidatesCrossSiteAndArchiveDependenciesAreExplicit', 'merchantHandoverItemChangesAndReopenInvalidateChecksWhileProductionAndForeignParcelsAreDenied']
CUSTOMER_ADMISSION_PG_REQUIRED += '''businessPreparationCrudReplayAndSourceBindingDoNotCreateShipment businessPreparationOrganizationFacilityAndRevokedAuthorityStayIsolated businessPreparationConcurrencyValidationAndEvidenceRollback'''.split()
CUSTOMER_ADMISSION_PG_REQUIRED += '''businessImportPreviewChunksReplayAndSourceConflictsPersistRealOutcomes businessImportParserIsolationRevocationAndFaultsCannotCreateUnconfirmedData'''.split()
CUSTOMER_ADMISSION_PG_REQUIRED += '''supportTicketConversationRequiresCurrentOwnerAndAssignedStaff supportTicketSameKeyRaceStaleVersionQuotaAndReceiptAreAtomic supportTicketScopedInboxAndIndependentStaffReply supportTicketStaffRevocationAssignmentAndHttpBoundaryDeny supportTicketMandatoryEvidenceRollbackAndDbPrivileges supportTicketShipmentBindingAndDisabledEnvironmentFailClosed'''.split()
REQUIRED[IDENTITY_GRANTS] += CUSTOMER_ADMISSION_PG_REQUIRED
CUSTOMER_MIGRATION_PG_REQUIRED = ['customerV7UpgradePreservesV6DataChecksumsAndCreatesNoBindings', 'customerIdentifierHasExactUniqueActiveAccountBinding', 'customerSessionsRefreshAndCsrfEnforceOwnPurposeForeignKeys', 'customerTablesRemainOwnerOwnedWithoutRuntimeDdlOrAuditEscalation']
CUSTOMER_MIGRATION_PG_REQUIRED += ['enrollmentV8UpgradePreservesPopulatedV7AndEarlierChecksums', 'enrollmentAndProofConstraintsDenyPlaintextWrongSubjectAndDeadline', 'enrollmentPersistenceHasLeastPrivilegeAndImmutableReceipts']
CUSTOMER_MIGRATION_PG_REQUIRED += ['customerQuotaV9PreservesV8ChecksumsAndExistingSystemReservations', 'customerQuotaConstraintsPreserveCountedNonPasswordAndRejectUnknownPolicies']
CUSTOMER_MIGRATION_PG_REQUIRED += ['recoveryV10UpgradePreservesV9AndRevokesOnlyUnsupportedUnboundRecovery', 'recoveryProofDatabaseRequiresSecurityVersionWithoutSession', 'proofReceiptDatabaseEnforcesPurposeRetentionAndNarrowPrivileges']
CUSTOMER_MIGRATION_PG_REQUIRED += ['profileV11UpgradePreservesV10IdentityDataChecksumsAndOldSystemWrites', 'profileDatabaseRequiresHistoryAndPreservesImmutableAccountVersionBinding', 'profileRuntimeCannotRewriteHistoryAuditReceiptOrDeleteEvidence', 'profileReceiptRequiresExactSubjectVersionRetentionAndContainsNoRawContact']
CUSTOMER_MIGRATION_PG_REQUIRED += ['reauthenticationV12UpgradePreservesV11ChecksumsAccountsAndSystemSessions', 'reauthenticationReceiptRequiresExactProofSessionVersionRetentionAndImmutablePrivileges']
CUSTOMER_MIGRATION_PG_REQUIRED += ['ownerConsentV13UpgradePreservesV12ReceiptsAndNarrowPrivileges', 'applicationV14UpgradePreservesV13ProfileAndRestrictsDraftHistory']
CUSTOMER_MIGRATION_PG_REQUIRED += ['addressV18UpgradePreservesV17DataChecksumsAndRuntimeBoundary', 'addressDatabaseDefaultHistoryAndImmutableOwnerCannotBeBypassed', 'addressReceiptForeignKeysBindExactSubjectVersionAndNoPlainContact']
CUSTOMER_MIGRATION_PG_REQUIRED += ['shippingDraftV19UpgradePreservesV18DataAndNarrowPrivileges']
CUSTOMER_MIGRATION_PG_REQUIRED += ['pilotV20UpgradePreservesV19DataAndSeedsExactlyApprovedSimulation', 'pilotV20DatabaseRejectsForgedPricesAndPaidObligations']
CUSTOMER_MIGRATION_PG_REQUIRED += ['businessV26UpgradePreservesPopulatedPersonalBookingAndOwnerGuards', 'managementV27UpgradePreservesPopulatedV26WithoutGrantingAuthority', 'reportingV28UpgradePreservesPopulatedBookingOrganizationAndExplicitGrants']
CUSTOMER_MIGRATION_PG_REQUIRED += ['facilityV31UpgradePreservesLegacySitesContactsAndAllPriorChecksums']
CUSTOMER_MIGRATION_PG_REQUIRED += ['stationV21UpgradePreservesV20SnapshotsAndSeedsNoStaffAuthority', 'stationV21DatabaseRejectsUnapprovedNetworkAndMutableAuthorityIdentity', 'stationV21OwnerProvisioningIsExplicitAuditedAndNotRuntimeCallable']
CUSTOMER_MIGRATION_PG_REQUIRED += ['businessV25UpgradePreservesPopulatedPreparationHistoryAndReceipts', 'businessV24UpgradePreservesPopulatedOrganizationAndOperatorReceipt', 'businessV23UpgradePreservesV22AndCannotGrantRuntimeAuthority']
CUSTOMER_MIGRATION_PG_REQUIRED += ['supportV22UpgradePreservesV21DataAndRequiresOperatorAuthority']
REQUIRED[IDENTITY_MIGRATION] += CUSTOMER_MIGRATION_PG_REQUIRED

# Owner-approved OTA V1: finite required inventory; focused evidence is not full acceptance.
REQUIRED[BASE + 'merchant.internal.domain.OrganizationTeamPolicyTests'] = [
    'templatesNeverGrantOrDelegateTeamFinanceOrPlatformByRole', 'grantsAreExplicitAndEveryFacilityMustBeCovered',
    'ownerAndTerminalRevokeAreProtectedAcrossAllTransitions', 'sensitiveInputDoesNotAppearInGeneratedToString']
CUSTOMER_ADMISSION_UNIT_REQUIRED['merchant.internal.domain.OrganizationTeamPolicyTests'] = REQUIRED[BASE + 'merchant.internal.domain.OrganizationTeamPolicyTests']
REQUIRED[BASE + 'identity.internal.infrastructure.CustomerProofProtectionTests'] += [
    'membershipProtectionBindsOrganizationRecipientTokenAndExactDeadline',
    'membershipContactEnvelopeRejectsTamperingCrossTenantAndSupportsRetainedKeys']
REQUIRED[BASE + 'identity.internal.infrastructure.SmtpCustomerDeliveryTests'] += [
    'membershipInvitationUsesArgoPostSingleUseFragmentAndTestSmtpOnly']
ORGANIZATION_TEAM_MIGRATION_REQUIRED = ['teamV34PreservesV32MembershipAndAddsNoAuthority', 'teamV34RejectsUnownedHistoryAndCrossOrganizationForeignKeys']
CUSTOMER_MIGRATION_PG_REQUIRED += ORGANIZATION_TEAM_MIGRATION_REQUIRED
REQUIRED[IDENTITY_MIGRATION] += ORGANIZATION_TEAM_MIGRATION_REQUIRED
ORGANIZATION_TEAM_PG_REQUIRED = [
    'teamOperatorGrantRemainsIndependentBoundedAuditedAndRuntimeDenied',
    'teamMembershipLifecycleReplaysConsumedProofAndPreservesOtherAccess',
    'teamInvitationRealOutboxResendAndAcceptanceReplaysWithoutDuplicateMembership',
    'teamOfflineAuthorityChangeInvalidatesInvitationAndProtectedDeliveryAtomically',
    'teamRuntimeDirectDmlCannotPromoteGrantForgeHistoryOrRemoveOwner',
    'teamDeclineAndLateAuditFailurePreserveMembershipAndOutboxAtomicity',
    'teamManagerDelegationCannotPromoteFinanceOrEscapeWarehouseAndProductionIsDenied',
    'teamExactInvitationExpiryAndPolicyChangeCannotLeaveUsableProtectedProof',
    'teamDirectoryUsesCurrentOrganizationPermissionAndDoesNotExposeCredentials']
CUSTOMER_ADMISSION_PG_REQUIRED += ORGANIZATION_TEAM_PG_REQUIRED
REQUIRED[IDENTITY_GRANTS] += ORGANIZATION_TEAM_PG_REQUIRED

# Owner-approved OSC exact finite inventory; source/test evidence only.
ORGANIZATION_SUPPORT_PG_REQUIRED = [
    'organizationSupportConversationSeparatesMerchantAndCarrierAndPreservesHistory',
    'organizationSupportReplayQuotaAndLateFailureAreAtomic',
    'organizationSupportNotificationsPreferencesAndReadReplayUseCommittedEvents',
    'organizationSupportFacilityScopeAssignmentAndRevocationFailClosed',
    'organizationSupportTypedTargetsEventsAndStaffBindingsCannotBeForged',
    'organizationSupportStrictHttpSearchAndProductionDenyWithoutSideEffects',
    'organizationSupportShipmentBindingUsesCanonicalBusinessReadAndImmutableFacility',
    'organizationSupportCandidatesFilterEligibilityBeforePaginationBeyondAdmissionLimit',
    'organizationSupportSchemaIsForwardOnlyAndDisabledByDefault']
CUSTOMER_ADMISSION_PG_REQUIRED += ORGANIZATION_SUPPORT_PG_REQUIRED
REQUIRED[IDENTITY_GRANTS] += ORGANIZATION_SUPPORT_PG_REQUIRED
ORGANIZATION_SUPPORT_MIGRATION_REQUIRED = ['organizationSupportV35PreservesV34DataChecksumsAndTeamCeilings']
CUSTOMER_MIGRATION_PG_REQUIRED += ORGANIZATION_SUPPORT_MIGRATION_REQUIRED
REQUIRED[IDENTITY_MIGRATION] += ORGANIZATION_SUPPORT_MIGRATION_REQUIRED
REQUIRED[BASE + 'orders.internal.domain.SupportCasePolicyTests'] = [
    'slaUsesConfiguredContinuousUtcTargets',
    'slaResponseDeadlineIsInclusiveAndLateCompletionStaysBreached',
    'slaResolutionUsesItsOwnGenuineCompletionTime',
    'slaHistoricalUnpublishedCasesNeverBecomeOnTimeByDefault',
    'slaFirstResponseRequiresHumanPublicApprovedMessage',
    'slaReopenPreservesOriginalResponsePolicyAndPriorCycle',
    'slaPolicyPublicationCannotRecomputeExistingSnapshot',
    'slaRejectsMissingInvalidPolicyAndNoncausalClockFacts',
    'normalizationPreservesVietnameseAndPersonalCompatibility', 'merchantNeverAcquiresCarrierLifecycleAuthority',
    'personalCategoriesDoNotExpandWithOrganizationContract', 'organizationSupportCannotBeEnabledByDefaultOrInProduction']
CUSTOMER_ADMISSION_UNIT_REQUIRED['orders.internal.domain.SupportCasePolicyTests'] = REQUIRED[BASE + 'orders.internal.domain.SupportCasePolicyTests']

TESTCONTAINERS_ONLY = {BASE + 'demo.PostgresTestcontainersTests', BASE + 'testsupport.TestcontainersRuntimePolicyTests', IDENTITY_MIGRATION, IDENTITY_GRANTS}
SUREFIRE_NAMES = {
    (BASE + 'demo.DemoSecurityEvidenceTests',
     'credentialsAndBearerTokenDoNotAppearInApplicationLogs(CapturedOutput)'):
        'credentialsAndBearerTokenDoNotAppearInApplicationLogs',
}


# Owner standing source/test additions; collector/privacy functions remain byte-for-byte AST equivalent.
CUSTOMER_ADMISSION_UNIT_REQUIRED['identity.internal.ProductionCustomerConfigurationTests'].append('staffUsesFixedAudienceAndRejectsCustomerAndSystemTokens')
CSKH_CLAIM_PG_REQUIRED = ['staffAuthorityBrowserUsesActualHttpsPostgresAndSmtp', 'staffCanonicalConcurrentReceiptLateFailureAndRevokedOperatorCannotBypassAuthority', 'staffResendInvalidatesOldProofAndConcurrentActivationHasOneReceipt', 'staffOutboxLeaseRecoveryExhaustionAndCancellationStayPurposeBound', 'staffExpiredCancelledAndLateAuditFailureCannotActivateIdentity', 'staffOfflineResendQuotaCountsCommittedRequestsAndPreservesExactReplay', 'claimIntakeHttpPersistsBoundHistoryAndNeverDecidesCompensation', 'claimEvidenceRequiresPersistedReservationScreeningAndCurrentAuthority', 'claimEvidenceHttpScreensPersistsRetriesAndDeniesRevocationAfterExternalIo', 'claimReportsAndNoticesUseActualScopedEventsAndTransactionalPreferences', 'claimIntakeBrowserUsesRealMerchantStaffAndPostgres', 'claimIntakeConcurrentReplayLateFailureAndCurrentMembershipAreEnforced', 'claimIntakeRejectsGeneralAndForeignTicketsAndIsDisabledByDefault']
CUSTOMER_ADMISSION_PG_REQUIRED += CSKH_CLAIM_PG_REQUIRED
CSKH_CLAIM_PG_INSERTIONS = [('customerEntryBrowserUsesActualHttpsPostgresAndSmtp', ['staffAuthorityBrowserUsesActualHttpsPostgresAndSmtp']), ('supportTicketConversationRequiresCurrentOwnerAndAssignedStaff', ['staffCanonicalConcurrentReceiptLateFailureAndRevokedOperatorCannotBypassAuthority', 'staffResendInvalidatesOldProofAndConcurrentActivationHasOneReceipt', 'staffOutboxLeaseRecoveryExhaustionAndCancellationStayPurposeBound', 'staffExpiredCancelledAndLateAuditFailureCannotActivateIdentity', 'staffOfflineResendQuotaCountsCommittedRequestsAndPreservesExactReplay']), ('organizationSupportReplayQuotaAndLateFailureAreAtomic', ['claimIntakeHttpPersistsBoundHistoryAndNeverDecidesCompensation', 'claimEvidenceRequiresPersistedReservationScreeningAndCurrentAuthority', 'claimEvidenceHttpScreensPersistsRetriesAndDeniesRevocationAfterExternalIo', 'claimReportsAndNoticesUseActualScopedEventsAndTransactionalPreferences', 'claimIntakeBrowserUsesRealMerchantStaffAndPostgres', 'claimIntakeConcurrentReplayLateFailureAndCurrentMembershipAreEnforced', 'claimIntakeRejectsGeneralAndForeignTicketsAndIsDisabledByDefault'])]
for _anchor, _methods in CSKH_CLAIM_PG_INSERTIONS:
    _at = REQUIRED[IDENTITY_GRANTS].index(_anchor) if _anchor is not None else len(REQUIRED[IDENTITY_GRANTS])
    REQUIRED[IDENTITY_GRANTS][_at:_at] = _methods
CSKH_CLAIM_MIGRATION_REQUIRED = ['staffMigrationFailureRollsBackDefinitionAndHistoryWithoutRepair', 'claimIntakeV38StartsEmptyPreservesPriorChecksumsAndRejectsFinancialStates', 'staffRoleBootstrapPreservesMigrationAndRuntimeLeastPrivilege', 'staffV36StartsDisabledAndRejectsRawAuthorityWrites', 'staffV36ProvisionRequiresSealAndReplaysWithoutNewAuthority', 'staffV37CanonicalReceiptsAreRevokeSafeAndNotOrganizationAuthority', 'staffV36RealCryptoActivationAndSessionAudienceStayIsolated']
CUSTOMER_MIGRATION_PG_REQUIRED += CSKH_CLAIM_MIGRATION_REQUIRED
REQUIRED[IDENTITY_MIGRATION] = CSKH_CLAIM_MIGRATION_REQUIRED + REQUIRED[IDENTITY_MIGRATION]
REQUIRED['com.elogistic.backend.identity.internal.ProductionStaffConfigurationTests'] = ['defaultsDoNotRequireOrGenerateAnySecret', 'explicitEnablementRequiresAllIndependentIsolationGates']
REQUIRED['com.elogistic.backend.identity.internal.infrastructure.StaffInvitationProtectionTests'] = ['staffFormatTwoIsPurposeSeparatedFromLegacySystemContextAndFingerprint', 'staffContextRequiresExplicitPurposeAndNoSystemRealm']
REQUIRED['com.elogistic.backend.identity.internal.web.ProductionStaffGuardTests'] = ['disabledBoundaryFailsClosedBeforeAuthenticationOrController', 'invitationAcceptRequiresTlsOriginStaffCsrfExactBodyAndRequestKey', 'runtimeEnvironmentFailureDoesNotIssueCsrfOrReadTokens', 'personalCommandReceiptRecoveryAdmitsOnlyClosedGetOperations']
REQUIRED['com.elogistic.backend.orders.internal.domain.ClaimIntakePolicyTests'] = ['allegationsAndDocumentReviewNeverBecomeAnAwardOrCarrierState', 'textIsMeasuredInUnicodeCodePointsAndDoesNotSilentlyTruncate']
REQUIRED['com.elogistic.backend.platform.internal.infrastructure.ReservedEvidenceBlobTests'] = ['serverReservationCreatesOnceAndExactRetryDoesNotOverwrite', 'reservationRejectsInvalidSizeKeyAndNonProgressingInput']
REQUIRED['com.elogistic.backend.platform.internal.infrastructure.PrivateEvidenceRetentionTests'] = ['exactDueObjectIsPurgedOnceWhileOtherObjectsAndFeatureStoresRemain', 'futureDeadlineWrongMetadataAndActiveTransactionNeverDelete', 'revokedChangedAndReplacedCapabilitiesCannotDeleteOrClaimAbsence', 'concurrentExactCleanupHasOneDeletionAndAuthorizedAbsence']
REQUIRED['com.elogistic.backend.platform.internal.infrastructure.PodEvidenceStagingTests'] = ['exactPartialStageResumesAfterRestartWithoutOverwritingDifferentPrefix', 'dueCleanupFindsOnlyExactPartialStageAndKeepsOtherNamespacesAndObjects', 'interruptedFinalHardlinkCanRecoverOrPurgeWithoutChangingCompletedBytes', 'activeStagingLockDeniesCleanupAndCompetingUploadWithoutDeletingPartialData']
REQUIRED['com.elogistic.backend.platform.internal.infrastructure.PodPrivateEvidenceInspectionTests'] = ['actualBytesAreStoredOnceAndOpaqueProofRequiresOriginalCurrentPermit', 'mismatchedBytesTypeAndScannerFailureNeverIssueEvidence', 'revocationDuringExternalIoAndExpiredLeaseNeverBecomeAcceptedMetadata', 'dbTransactionMissingDedicatedConfigurationAndUnpersistedMetadataFailClosed']
REQUIRED['com.elogistic.backend.workflow.internal.CourierPodInspectionTests'] = ['ordersOpaqueResultRetainsOriginalPermitAndActualPlatformObservation', 'unavailablePlatformNeverConstructsAnOrdersInspectionFromClientMetadata']
REQUIRED['com.elogistic.backend.platform.internal.infrastructure.PodPrivateEvidenceConfigurationTests'] = ['disabledDefaultsNeverCreateFilesOrEnableExistingFeatureAuthority', 'independentPolicyAndDisjointNamespaceGatesAreRequiredBeforeActivation']
REQUIRED['com.elogistic.backend.platform.internal.infrastructure.S3PrivateEvidenceStoreTests'] = ['privateReservedUploadUsesConditionalSseWriteAndIntegrityCheckedRead', 'exactConditionalRetryReadsExistingContentButNeverOverwritesDifferentContent', 'wrongContentEncryptionMetadataOrLengthFailsClosed']
REQUIRED['com.elogistic.backend.platform.internal.infrastructure.ClamAvEvidenceScreeningTests'] = ['realClamInstreamProtocolAndMimeValidationAreFailClosed', 'mismatchedPolyglotAndActivePdfNeverReachScanner']
REQUIRED['com.elogistic.backend.platform.internal.infrastructure.S3PrivateEvidenceHttpTests'] = ['sdkPerformsPrivateConditionalWriteAndIntegrityReadOverHttp']
REQUIRED['com.elogistic.backend.platform.internal.infrastructure.PrivateEvidenceConfigurationTests'] = ['disabledConfigurationRequiresNoCredentialProviderOrStoragePath', 'explicitEnablementRejectsProductionAndMissingIndependentGates']

# Owner ADM-02-08: finite new cases only; all report/privacy collector functions stay unchanged.
REQUIRED[IDENTITY_MIGRATION] = ['adminOnboardingForwardMigrationsPreserveHistoryAndPrivatePrivileges', 'adminOnboardingGuardsPreserveUnmarkedStaffWriterUpdates', 'adminEnvironmentBindingIsPhysicalRequestBoundAndTerminal', 'adminProvisionReservationRequiresSealAndCurrentOperatorReplay', 'adminProtectedInvitationUsesCanonicalActivationAndTerminalRevocation', 'isolatedFirstRootRequiresGenuineProofAndCannotReactivateAfterDisable', 'adminConcurrentIssueAndAcceptanceHaveOneCommittedEffect', 'adminResendQuotaExpiryAndCancelNeverRenewOldProofs', 'rootResendAndCancelPreserveInitialBindingAndQuarantineRealm', 'adminV40DdlFailurePreservesV39AndRetriesWithoutRepair', 'adminCollisionsAndRecreatedOperatorCannotTakeOverExistingIdentity', 'adminWorkerLeaseRecoveryAndCancellationRespectCurrentEligibility'] + REQUIRED[IDENTITY_MIGRATION]
REQUIRED[BASE + 'notifications.internal.application.AdminDashboardTests'] = ['exactCountsMoneyAndSeparateUnavailableSources', 'validationTimezoneAndBoundedFilters', 'snapshotActorQueryExpiryTamperAndDriftDeny', 'permissionsEmptyCohortAndFinancialDrillRequireBothCapabilities', 'weekMonthAndSingleDayBucketsClipCalendarEdgesWithoutDoubleCounting']
REQUIRED[BASE + 'identity.internal.AdminConfigurationTests'] = ['onboardingDefaultsOffAndRejectsImplicitOrProductionActivation', 'adminReadGateIsOffByDefaultWithoutDatabaseAccess', 'productionProfilesDenyEvenWhenLocalFlagsAreRequested', 'unsupportedEnvironmentNeverAdmitsFromAFlag']
REQUIRED[IDENTITY_GRANTS] = ['adminDashboardTwoConnectionPoolAndUnavailableDatabase', 'adminDashboardInvitationHttpSecurityAndRealLogin', 'adminDashboardSixApisAndSystemAdmission', 'adminDashboardCanonicalCohortAndPii', 'adminDashboardGranularPermissionIsolation', 'adminDashboardDefaultOffAndRevocation', 'adminDashboardSnapshotTamperReplayAndDrift', 'adminDashboardReadOnlyAndScopeLifetime', 'adminDashboardRealHttpsBrowserAndPostgres', 'adminDashboardConcurrentAuthoritySnapshot', 'adminDashboardPartialRevocationAndAudience', 'adminDashboardBusinessAndPersonalCohort'] + REQUIRED[IDENTITY_GRANTS]

# Owner-approved P0: exact finite source inventory, never dynamic test discovery.
ADMIN_P0_UNIT_REQUIRED = {'com.elogistic.backend.identity.internal.BusinessContactConfigurationTests': ['legacyCompositionStaysDisabledWithoutV41OptIn',
                                                                               'productionAliasesAndWrongPhysicalPurposeCannotEnableContactWorkflow',
                                                                               'explicitLocalTestSandboxCompositionCanRequestThePhysicalSchemaGate'],
 'com.elogistic.backend.identity.internal.infrastructure.SmtpCustomerDeliveryTests': ['merchantNoticesUseFourFixedTemplatesWithoutIdentityProof',
                                                                                      'merchantNoticeInvalidInputIsRejectedBeforeSmtp',
                                                                                      'merchantNoticeRetainsIdentityTlsFailureAndRetrySemantics'],
 'com.elogistic.backend.identity.internal.web.ProductionIdentitySecurityTests': ['currentSessionStorageFailureIs503WithoutAuthenticationOrSessionRevocation'],
 'com.elogistic.backend.merchant.internal.MerchantGovernanceConfigurationTests': ['localGovernanceRequiresEveryIndependentGate',
                                                                                  'applicantGateDoesNotActivateOrRequireAdminAuthentication',
                                                                                  'protectionUsesRetainedConfiguredKeysWithoutDefaultOrGeneration'],
 'com.elogistic.backend.merchant.internal.infrastructure.MerchantActivationFailuresTests': ['canonicalActivationConflictsHaveFinitePublicCodes',
                                                                                            'unrelatedFailuresAndWrongSqlStatesAreNeverReclassified'],
 'com.elogistic.backend.merchant.internal.infrastructure.ProtectedGovernancePayloadsTests': ['contextBindingTamperAndRetainedKeysAreFailClosed'],
 'com.elogistic.backend.notifications.internal.MerchantApplicationNoticeConfigurationTests': ['localTestOnlyAndIndependentIdentityGatesRemainMandatory'],
 'com.elogistic.backend.notifications.internal.infrastructure.ProtectedMerchantNoticeRecipientTests': ['everyBindingAndRetainedKeyIsRequiredWithoutPlaintextFallback'],
 'com.elogistic.backend.platform.internal.infrastructure.MerchantPrivateEvidenceConfigurationTests': ['merchantUsesCanonicalPrivateStoreWithoutEnablingClaimOrStaffAuthority',
                                                                                                      'claimSecurityGatesAndProductionDenialRemainIndependent'],
 'com.elogistic.backend.workflow.internal.application.AdminApplicationMetricsTests': ['submittedPopulationAndTerminalDurationUseDifferentCorrectDenominators',
                                                                                      'emptyAndUnavailableSourcesNeverInventObservedProcessingTimes',
                                                                                      'invalidStatesDuplicateIdsAndUnboundTerminalFactsFailClosed',
                                                                                      'vietnamFirstSubmissionBucketsPartitionCalendarWithoutCountingTerminalEventDay'],
 'com.elogistic.backend.workflow.internal.web.MerchantGovernanceProblemsTests': ['approvedConflictAndPolicyProblemsHaveSafeFiniteHttpResponses']}
ADMIN_P0_PG_REQUIRED = ['adminGovernanceCommandAdmissionAndRollback',
 'adminGovernanceCommandPurposeAndLifetime',
 'adminGovernanceCommandRevocationAndExpiry',
 'adminGovernanceCommandConcurrentRevoke',
 'adminGovernanceV41SchemaAndAcl',
 'adminGovernanceStepUpReplayAndConsume',
 'adminGovernanceStepUpLimitsAndBinding',
 'adminGovernanceDirectDmlDenials',
 'adminShipmentOversightSnapshotAndPrivacy',
 'businessContactSmtpClearingAndAtomicConsume',
 'businessContactContextReplayAndLimits',
 'businessContactWrongBindingExpiryAndTamper',
 'businessContactSuspendedTransactionAndRevocation',
 'adminGovernanceStepUpConstructedContextDenial',
 'businessContactConcurrentConfirmationAndReceiptBinding',
 'businessContactWrongSubjectAndSession',
 'businessContactActualCustomerHttpAndOwnership',
 'merchantGovernanceCurrentScopeAndRevocation',
 'merchantWorkflowV42DraftCompatibilityAndDenial',
 'merchantV42ScreenedEvidenceAndImmutableSubmission',
 'merchantV42HttpEvidenceAndSubmissionNegatives',
 'merchantV42IndependentAssignmentReviewAndInformationRequest',
 'governanceIdentityOwnedContextsBindResourceAndLifetime',
 'submittedBusinessContactFactHistoryAndAuthority',
 'submittedBusinessContactFactSecurityVersion',
 'merchantV42RealHttpsIndependentRejection',
 'merchantV43AtomicApprovalAndBoundNotices',
 'merchantV43RealHttpsIndependentApproval',
 'merchantV43LegacyKeyClearanceFailsClosed',
 'merchantV43OppositeDecisionsCommitOnlyOneOutcome',
 'merchantV43ActivatedBusinessKeyCannotBeReused',
 'merchantV43RejectionCommitsOneBoundNotice',
 'merchantV43ScopedAuditProjectsMetadataOnly',
 'merchantV43ApplicationFactsVerifyIdentityAndCanonicalCohort',
 'merchantV43DashboardV2CanonicalSnapshotAndCompatibility',
 'adminCoreRealHttpsCustomerToIndependentActivation',
 'merchantWorkAndOrganizationAuditCurrentAuthority',
 'merchantV43SchemaAndWriterAcl',
 'merchantV42RealHttpsReviewerFlow',
 'merchantV42ReassignmentRequiresFreshReview',
 'merchantGovernanceRejectsConstructedIdentityContexts',
 'merchantGovernanceV42SchemaAndOperatorReceipts']
for _name, _methods in ADMIN_P0_UNIT_REQUIRED.items():
    if _name == IDENTITY_HTTP_UNIT:
        IDENTITY_HTTP_UNIT_REQUIRED[0:0] = _methods
    else:
        REQUIRED.setdefault(_name, []).extend(_methods)
REQUIRED[IDENTITY_GRANTS][12:12] = ADMIN_P0_PG_REQUIRED

IAM_ONBOARDING_PG_REQUIRED = ['iamOnboardingProvisionResendActivationAndDelivery', 'iamOnboardingRealHttpsBrowserLifecycle']
REQUIRED[IDENTITY_GRANTS][0:0] = IAM_ONBOARDING_PG_REQUIRED
IAM_ONBOARDING_UNIT_REQUIRED = {
    BASE + 'identity.internal.web.IamInvitationHttpTests': '''provisionUsesCurrentSessionAndAccepted201ResourceHeaders
authorityDenialPrecedesProvisionBodyValidation unknownFieldsDuplicateJsonAndCallerSuppliedIdentityAreRejected
unauthorizedTargetHidesPreconditionsAndDoesNotReserveQuota resendRequiresStrongVersionAndOriginalOperationKey
activationUsesEnvelopeLocatorSecretAndPreauthWithoutSessionIssuance legacyAndMalformedTokensNeverReachApplicationOrLimiter
crossPurposeCookiesAndOriginCannotActivate csrfFailureIsRejectedBeforeSecretConsumption
quotaAndStorageFailureNeverClaimActivationOrLeakDiagnostics unavailableDefaultOffSurfaceDoesNotPerformAnyCommand
validBearerGuardOwnsAdministrationAdmissionAndRequestPrivacyHeaders'''.split(),
    BASE + 'identity.internal.infrastructure.IamInvitationJobsTests': '''envelopeRejectsLegacyNonCanonicalAndZeroSelectorsAndNeverPrintsSecret
maintenanceRunsWithoutSenderIsBoundedAndStaleHealthDeniesIssuance unavailablePhysicalBindingPreventsPurgeAndSending
providerOutcomesCloseOwnedDeliveryBeforeAcknowledgingTheExactLease providerExceptionClosesDeliveryAndLeavesLeaseUnacknowledged
lostAcknowledgementNeverResendsInsideTheSameAttempt blockedProviderCannotStarveMaintenanceAndRevokedBindingStopsIssuance'''.split(),
    BASE + 'identity.internal.IamOnboardingConfigurationTests': '''defaultOffAndNoDeliveryWithoutOnboarding
exactFlagsAndLocalTestProfilesFailClosed environmentAndForwardedTrustCannotBeLabelsForProduction'''.split(),
}
REQUIRED.update(IAM_ONBOARDING_UNIT_REQUIRED)

STAFF_DIRECTORY_PG_REQUIRED = ['staffDirectoryScopeMaskAuditAndRollback', 'staffDirectoryGenuineHttpsLifecycle']
REQUIRED[IDENTITY_GRANTS][2:2] = STAFF_DIRECTORY_PG_REQUIRED
STAFF_DIRECTORY_UNIT_REQUIRED = {
    BASE + 'identity.internal.application.StaffDirectoryTests': '''ownerPausedListNeverReadsOrAuditsTheProjection
detailUsesExactTargetAndNeverUsesIamTargetMutationAuthority missingIamOrRealmDeniesBeforeReadingStaff
bindingLossAndAuditFailureDoNotReturnAStaffResponse expiryAfterProjectionRejectsAndInputBoundsDoNotReadTheSource'''.split(),
    BASE + 'identity.internal.web.StaffDirectoryHttpTests': '''closedQueryValidationFollowsCurrentAuthorityAndPreventsExecution
currentQueriesProduceExactMaskedJsonAndPrivacyHeaders unknownOrForeignDetailIsGenericAndUnavailableDoesNotBecomeEmptySuccess'''.split(),
    BASE + 'identity.internal.StaffDirectoryConfigurationTests': '''defaultOffAndExactFlagAreRequired
onlyIsolatedLocalTestProfilesAreAdmitted missingEnvironmentSandboxOrForwardedTrustFailsClosed'''.split(),
}
REQUIRED.update(STAFF_DIRECTORY_UNIT_REQUIRED)
DOCKER_PREVIEW_UNIT_REQUIRED = {
    BASE + 'testsupport.DockerIamLocalRuntimeTests': ['modeIsExplicitAndCannotConvertAnExistingPreview'],
}
REQUIRED.update(DOCKER_PREVIEW_UNIT_REQUIRED)
SECURITY_EVENTS_PG_REQUIRED = ['securityEventsOwnHistoryScopePaginationReplayAndRollback']
REQUIRED[IDENTITY_GRANTS][4:4] = SECURITY_EVENTS_PG_REQUIRED
SECURITY_EVENTS_UNIT_REQUIRED = {
    BASE + 'identity.internal.application.SecurityEventsTests': '''cursorBindsSubjectRealmWindowTypeAndUnsignedUuidTieOrdering
currentAuthorityPrecedesProjectionAndInputValidation invalidCanonicalTimeRangeLimitsAndTypesNeverReadTheSource
outOfWindowUnknownTypeDuplicateAndNonDescendingRowsFailClosed auditFailureAndBindingLossCannotReturnAResult
finalSessionExpiryRejectsTheReadAfterAudit'''.split(),
    BASE + 'identity.internal.web.SecurityEventsHttpTests': '''authorityPrecedesUnknownDuplicateQueryAndBodyValidation
closedResponseAndPrivacyHeadersRetainCoverageWithoutHealthClaims failureCodesStaySafeAndNeverBecomeEmptySuccess'''.split(),
    BASE + 'identity.internal.SecurityEventsConfigurationTests': '''defaultOffExactFlagAndIsolatedProfilesAreRequired
missingPhysicalEnvironmentTlsOrSandboxConfigurationFailsClosed'''.split(),
}
REQUIRED.update(SECURITY_EVENTS_UNIT_REQUIRED)

IAM_OPERATIONS_PG_REQUIRED = ['iamOperationsScopeTransportAuditAndRollback', 'iamOperationsReadTimeoutFailsClosedAndRecovers', 'iamOperationsConcurrentReaderRevocationIsSerialized']
REQUIRED[IDENTITY_GRANTS][5:5] = IAM_OPERATIONS_PG_REQUIRED
IAM_OPERATIONS_UNIT_REQUIRED = {
    BASE + 'identity.internal.application.IamOperationsTests': '''authorizedNullAndEmptyEachAppendExactlyOneAccountTargetReadAudit
missingAuthoritySelfAndExcludedTargetNeverReadMetadataOrEvents malformedTimesFiltersAndCursorNeverQueryEvents
keysetPreservesUnsignedUuidOrderingAndBindsEveryDimension malformedStoredDeliveryAndForeignUnsortedEventsFailBeforeReadAudit
auditFaultBindingLossAndFinalExpiryCannotPublishResult'''.split(),
    BASE + 'identity.internal.web.IamOperationsHttpTests': '''admissionAndTargetAuthorityPrecedeClosedQueryAndBodyValidation
exactDeliveryAndEventDtosHavePrivateHeadersAndCanonicalTimes sourceAndAuthorizationErrorsStaySafeAndDoNotBecomeSuccessfulEmpty'''.split(),
    BASE + 'identity.internal.IamOperationsConfigurationTests': ['independentDefaultOffAndIsolatedLocalTestRequirements'],
}
REQUIRED.update(IAM_OPERATIONS_UNIT_REQUIRED)

CONFIGURATION_READ_PG_REQUIRED = ['adminConfigurationScopeSnapshotBindingAndNoWrites', 'adminConfigurationFinalExpirySourceFailureAndClockBack', 'adminConfigurationTimeoutRecoveryAndConcurrentRevocation']
REQUIRED[IDENTITY_GRANTS][8:8] = CONFIGURATION_READ_PG_REQUIRED
CONFIGURATION_READ_UNIT_REQUIRED = {
    BASE + 'platform.internal.infrastructure.StartupConfigurationFactsTests': '''defaultsOffAndNotReadyNeverReturnFalseSuccess
snapshotIsAllowlistedImmutableAndCapturedOnce malformedOptionalFlagMakesWholeSourceUnavailableWithoutRewritingOwner
isolationAndCanonicalOptInAreMandatory sourceChecksCurrentAuthorityBeforeExistenceAndAfterRead environmentMismatchIsUnavailable'''.split(),
    BASE + 'workflow.internal.web.AdminConfigurationHttpTests': '''closedResponseAndSafeHeadersMatchReviewedWire
queryAndBodyRejectedBeforeSourceAfterAuthority invalidSessionAndFinalRevocationNeverPublishSnapshot
unavailableInvalidMetadataAndFutureSnapshotAre503NotEmpty noWriteHandlerExists customerAudienceCannotEnterConfigurationAdmission'''.split(),
}
REQUIRED.update(CONFIGURATION_READ_UNIT_REQUIRED)

ADMIN_NOTIFICATIONS_PG_REQUIRED = ['adminNotificationsCurrentEventReplayReassignmentAndReadPurity', 'adminNotificationsOtherReviewerAuthorityDisabledAndRevokedScope', 'adminNotificationsConcurrentReassignmentFailsWithoutMixedPage', 'adminNotificationsSourceTimeoutRecoversAndExpiredScopeDenies', 'adminNotificationsOldRevisionDisappearsAfterRealResubmission']
REQUIRED[IDENTITY_GRANTS][8:8] = ADMIN_NOTIFICATIONS_PG_REQUIRED
ADMIN_NOTIFICATIONS_UNIT_REQUIRED = {'com.elogistic.backend.notifications.internal.application.CurrentAdminWorkNotificationsTests': ['projectsRealEventWithClosedCoverageAndCanonicalLink', 'admissionPrecedesMalformedInput', 'strictWindowAndCanonicalPageRejectBeforeSource', 'emptyAuthorizedProjectionHasNoUnreadOrHistoricalClaim', 'invalidSourceOrderingIdentityBoundsOrDuplicatesFailClosed', 'postgresUnsignedUuidTiesRemainDescending'], 'com.elogistic.backend.workflow.internal.web.AdminWorkNotificationsHttpTests': ['closedWireAndRequestIdHeaders', 'unknownDuplicateQueryAndBodiesRejectBeforeSource', 'authorityPrecedesQueryAndBodyValidation', 'boundedErrorsNeverLeakRowsOrDetails', 'routeHasNoWriteHandler'], 'com.elogistic.backend.identity.internal.AdminWorkFeedBindingTests': ['defaultOffAndConditionalBindingDoesNotEnableOtherFeatures', 'canonicalLocalTestCompositionAllowsOnlyDirectTls', 'productionDemoMigrationWrongRealmAndMissingProfilesFailStartup']}
REQUIRED.update(ADMIN_NOTIFICATIONS_UNIT_REQUIRED)
# Accepted NWS / Menu2 read-preparation / dual-audience S1 source, released together.
# Explicit names and source order: missing, skipped or renamed invocations still fail.
BASELINE_PG_INSERTIONS = [
    ('adminNotificationsCurrentEventReplayReassignmentAndReadPurity', [
        'biaOwnershipSchemaBindsCarrierEventsToCanonicalOwners',
        'nwsV44DedicatedOperationsSchemaAndAudience',
        'stationCounterOrdersRequiresCurrentVerifiedRevision',
        'nwsOperationsInvitationAndAudienceIsolation',
        'nwsNetworkOperatorReceiptAndRuntimeAclAreBound',
        'nwsOperationsOutboxFailureRetryAndCancellationArePurposeBound',
        'nwsScopedIntakeReusesAtomicCustodyAndCurrentAuthority',
        'nwsRealHttpsBrowserAndPostgres']),
    ('adminDashboardTwoConnectionPoolAndUnavailableDatabase', ['nwsAdminCarrierDirectoryIsPermissionBound']),
    ('merchantGovernanceCurrentScopeAndRevocation', [
        'organizationLifecycleV47PreparationSchema',
        'organizationLifecycleV47PreparationHttps',
        'merchantR01SearchCommentsAndScope',
        'merchantR01ComparisonAndHttps',
        'merchantR01ProfileAndMembers']),
    ('merchantWorkAndOrganizationAuditCurrentAuthority', [
        'biaRealHttpsCustomerApplicationToBusinessStation']),
    ('businessBookingPersistsSharedParcelsUnpaidSnapshotAndPrivateLabels', [
        'biaBusinessIntakeUsesCanonicalTimestampOwnershipAndAtomicPipeline',
        'biaBusinessHandlingRetainsOrganizationOwnershipAndUnpaid']),
]
BASELINE_PG_REQUIRED = [method for _, methods in BASELINE_PG_INSERTIONS for method in methods]
for _anchor, _methods in BASELINE_PG_INSERTIONS:
    _at = REQUIRED[IDENTITY_GRANTS].index(_anchor)
    REQUIRED[IDENTITY_GRANTS][_at:_at] = _methods
REQUIRED[IDENTITY_MIGRATION][0:0] = ['nwsForwardUpgradePreservesV43RowsChecksumsAndPrivateGuardBoundary']
BASELINE_UNIT_REQUIRED = {
    BASE + 'identity.internal.ProductionOperationsConfigurationTests': [
        'dedicatedOpsDefaultsOffAndCannotEnableInProductionOrCustomerRollout',
        'stationCounterRequiresBothTestBindingsAndOptIn'],
    BASE + 'merchant.internal.infrastructure.MerchantViewCursorTests': [
        'cursorBindsCurrentActorRealmAuthorityQuerySourceSizeAndDeadline'],
    BASE + 'merchant.internal.infrastructure.OrganizationCasePolicyTests': [
        'ownerV1HasExactLimitsAndNoInventedRetentionOrTransferAuthority'],
}
REQUIRED.update(BASELINE_UNIT_REQUIRED)

# Owner-approved M0 snapshot amendment: extend, never replace, the released inventory.
PRICING_SNAPSHOT_PG_INSERTIONS = [
    ('pilotQuoteRejectsUnsupportedRoutesOversizeAndNonOrdinaryGoods', [
        'pilotTariffSupersessionKeepsIssuedQuoteAndUnpaidBookingSnapshot']),
    ('businessQuoteUsesSeparateContractExactTariffAndScopedReceipts', [
        'businessContractTariffDoesNotFollowUnrelatedPublicSupersession']),
]
PRICING_SNAPSHOT_PG_REQUIRED = [method for _, methods in PRICING_SNAPSHOT_PG_INSERTIONS for method in methods]
for _anchor, _methods in PRICING_SNAPSHOT_PG_INSERTIONS:
    _at = REQUIRED[IDENTITY_GRANTS].index(_anchor)
    REQUIRED[IDENTITY_GRANTS][_at:_at] = _methods

PUBLICATION_COVERAGE_PG_REQUIRED = ['publicationResourcePredicateRequiresExactOwnedWriteTransactionAndPublicRoute']
_at = REQUIRED[IDENTITY_GRANTS].index('biaOwnershipSchemaBindsCarrierEventsToCanonicalOwners')
REQUIRED[IDENTITY_GRANTS][_at:_at] = PUBLICATION_COVERAGE_PG_REQUIRED
PUBLIC_ESTIMATE_PG_REQUIRED = [
    'publicEstimateUsesRealPublicTariffWithoutIssuingQuoteOrPrivateContract',
    'publicEstimateRejectsPrivateFieldsInvalidRouteBoundsAndExcessParcels',
    'publicEstimatePreservesHttpsOriginAndExactOperationBoundary',
    'publicEstimateCannotActivateDisabledOrProductionPilot',
]
_at = REQUIRED[IDENTITY_GRANTS].index('pilotQuoteUsesApprovedRoutesExactFeesAndImmutableFifteenMinuteSnapshot')
REQUIRED[IDENTITY_GRANTS][_at:_at] = PUBLIC_ESTIMATE_PG_REQUIRED


# R28 producer: additive inventory, existing owned PG lifecycle remains unchanged.
REQUIRED[BASE + 'identity.internal.ProductionPricingConfigurationTests'] = ['dedicatedPricingDefaultsOffAndCannotEnableInProductionOrCustomerRollout']
PRICING_PUBLICATION_PG_REQUIRED = ['r28RealHttpsInvitationSessionAndScopedCallback', 'r28FreshAndV49UpgradePreserveChecksumsAndExposeOnlyExplicitAcl', 'r28GenuineSmtpActivationLoginAndExplicitScopeHaveSeparatePurpose', 'r28R29CannotPublishAndCanonicalReferencesCannotBeInvented', 'r28GrantRevokeReplayAndReceiptFailureAreAtomic', 'r28ContextLifetimeSuspensionExpiryAndMandatoryAuditFailClosed', 'r28ConcurrentRevokeSerializesAfterCurrentCallbackCommit']

REQUIRED[IDENTITY_GRANTS][0:0] = PRICING_PUBLICATION_PG_REQUIRED

REQUIRED[BASE + 'pricing.internal.TariffPublicationConfigurationTests'] = ['publicationDefaultsOffAndRequiresMatchingGenuineLocalTestProducer']
TARIFF_PUBLISHER_PG_REQUIRED = ['tariffGenuinePublisherDraftPreviewPublishReplayAndImmutableReader', 'tariffPublisherScopeAndAuditRollbackAreAtomic', 'tariffConcurrentPublicationHasOneEffectiveVersion']
REQUIRED[BASE + 'identity.internal.infrastructure.IdentityGrantApplicationTests'][0:0] = TARIFF_PUBLISHER_PG_REQUIRED

TARIFF_PERSISTENCE_MIGRATION_REQUIRED = ['tariffV51FreshAndUpgradePreservePublishedQuotesAndChecksums', 'tariffV51RejectsMalformedSnapshotsAndRuntimeDirectWrites']
REQUIRED[IDENTITY_MIGRATION][0:0] = TARIFF_PERSISTENCE_MIGRATION_REQUIRED
REQUIRED[BASE + 'identity.internal.ProductionCourierConfigurationTests'] = ['nativeCourierDefaultsOffAndRequiresEveryLocalTestGate', 'shortExpiryRequiresIsolatedCourierHttpsTestHost']
COURIER_NATIVE_PG_REQUIRED = ['courierNativeFreshUpgradeAndPurposeAcl', 'courierNativeRecoveryGenericPurposeAndRollback', 'courierNativeRecoveryExpiryAndProofIsolation', 'courierNativeRealHttpsSessionLifecycle', 'courierNativeSmtpActivationJsonSessionsAndReplay', 'courierNativeContextLifetimeActivityRollbackAndExpiry']
REQUIRED[IDENTITY_GRANTS][len(TARIFF_PUBLISHER_PG_REQUIRED):len(TARIFF_PUBLISHER_PG_REQUIRED)] = COURIER_NATIVE_PG_REQUIRED

REQUIRED[BASE + 'identity.internal.ProductionWorkforceConfigurationTests'] = ['workforceIsDefaultOffAndRequiresEveryExistingPurposeInSameLocalTestBinding', 'exceptionGrantsRequireTheirOwnExplicitTestOptIn']
WORKFORCE_PG_REQUIRED = ['workforceSystemIamContextIsCurrentAndCommitBound', 'workforceRuntimeInvitationAtomicReplayAndDelivery', 'workforceGenuineHttpsInvitationAndNativeConsumer', 'workforceSiteGrantRevokeAndNativeReadAreAtomic', 'workforceGenuineBrowserLifecycle', 'workforceV52UpgradePreservesCourierEvidenceAndNarrowAcl', 'workforceDeliveryAssignmentCandidatesAreScopedAndCommitBound', 'stationReleasePrivateEvidenceFragmentPreservesExistingAuthorityAndHistory', 'workforceStationReleasePermissionsRemainNativeScopedAndPreserveAcl', 'workforceAssignmentCatalogPurposeAndExistingIdentityTruth']
REQUIRED[IDENTITY_GRANTS][len(TARIFF_PUBLISHER_PG_REQUIRED):len(TARIFF_PUBLISHER_PG_REQUIRED)] = WORKFORCE_PG_REQUIRED
REQUIRED[BASE + 'identity.internal.ProductionNetworkRequirementsTests'] = ['networkWritesAreDefaultOffAndRequireTheAcceptedLocalTestBindings']
NETWORK_PG_REQUIRED = ['networkPersistentExceptionsPreserveFinanceAndAuthorization', 'networkSevenPermissionsForwardTestAmendmentPreservesAcl', 'networkExplicitCurrentAuthorityIsPhysicalAndCommitBound', 'networkRegistryMutationsAreVersionedAtomicAndReplaySafe', 'networkGenuineHttpsRegistryLifecycle']
REQUIRED[IDENTITY_GRANTS][len(TARIFF_PUBLISHER_PG_REQUIRED) + len(WORKFORCE_PG_REQUIRED):len(TARIFF_PUBLISHER_PG_REQUIRED) + len(WORKFORCE_PG_REQUIRED)] = NETWORK_PG_REQUIRED
REQUIRED[BASE + 'identity.internal.ProductionFinanceChargesConfigurationTests'] = ['financeRequiresExplicitIsolatedWorkforceAndSandboxHttps']
FINANCE_CHARGES_PG_REQUIRED = [
    'financeWorkforceSmtpActivationAndPurposeIsolation',
    'financeGenuineHttpsSessionAndSystemScopes',
    'financeV56UpgradePreservesExistingStaffAndNarrowAcl',
]
REQUIRED[IDENTITY_GRANTS][0:0] = FINANCE_CHARGES_PG_REQUIRED
REQUIRED[BASE + 'identity.internal.web.ProductionFinanceCapabilitiesHttpTests'] = [
    'receiptUsesUnambiguousSiblingRouteAndImmutableTargetVersion',
    'revokeSeparatesTargetAndCapabilityVersionsAndRejectsMalformedCommandsBeforePort',
]
REQUIRED[BASE + 'finance.internal.infrastructure.FinanceChargeReadsTests'] = [
    'cancellationReleasesOnlyAnAuthorizedUnpaidObligationAndNeverInfersANewPayment',
    'filtersExactScopesBeforePagingAndPreservesUnpaidFacts',
    'organizationCannotReadPersonalOrForeignOrganizationAndMissingIsIndistinguishable',
    'wrongObligationNamespaceNeverAuthorizesRows',
    'facilityRequiresBothActualOwningOrganizationAndNonNullMerchantFacility',
    'currentAuthorityIsRecheckedBeforeDisclosureAndRejectsEscapedTransaction',
    'cursorRejectsChangedActorPermissionFiltersAndScopeWithoutDisclosingRows',
    'supportedFiltersAreAppliedBeforeLimitAndMalformedCursorAndFilterFailClosed',
]
REQUIRED[BASE + 'orders.internal.infrastructure.BookingChargeFactsTests'] = [
    'personalAndBusinessReturnOnlyStoredPriceFactsWithoutRepricingOrContactData',
    'missingOrMismatchedStoredBindingFailsClosedIncludingNullFacility',
    'escapedDisabledRevokedAndCorruptSnapshotCannotReturnDetail',
]
REQUIRED[BASE + 'workflow.internal.FinanceChargeQueriesTests'] = [
    'mapsOnlyGenuineCallbackScopesAndExactPhysicalResource',
    'detailUsesStoredFinanceBindingAndReadmitsAfterOrdersCollaboration',
    'balanceUsesCurrentOrderEvidenceAndRequiresReadmissionBeforeDisclosure',
    'deniedFinanceOrMissingRequestCannotReachOrdersSnapshot',
]
REQUIRED[BASE + 'workflow.internal.web.FinanceChargesHttpTests'] = [
    'validatesOriginDuplicateSelectorsAndGetBodyBeforeAnyRead',
    'explicitBalanceIsASeparateReadAndCannotAcceptClientAmounts',
    'minimalNoStoreResponseUsesOnlyValidatedOwnerQuery',
    'authorityAndDependencyErrorsNeverReturnPrivateDetail',
]
REQUIRED[BASE + 'orders.internal.infrastructure.StationParcelReadsTests'] = [
    'expectedIncomingTripLabelsPreserveExactIdentityWithoutInventingDestinationPossession',
    'expectedTripRequiresPhysicalCurrentExactMembershipAndWholeReadDenial',
    'originTransferDetailLabelsDoNotClaimCurrentHoldOrOwnOperationReceipt',
    'originTransferDetailRequiresCurrentExactOriginCommittedSetAndPhysicalProof',
    'recordedLabelsPreserveOriginalReceiptIdentityWithoutCurrentCustodyClaim',
    'recordedLabelsRequirePhysicalCurrentOwnReceiptProofBeforeAndAfterRead',
    'recordedLabelsRejectMalformedPartialForeignAndUnconfirmedBindings',
    'immutableLabelsExcludeHistoricalStateAndDoNotTreatS1AsCurrentCustody',
    'labelReaderPreservesPhysicalCurrentHeldBoundedAndWholeReadDenial',
    'exactPersonalAndBusinessBindingsReturnSixFieldsInInputOrderWithoutWrites',
    'requireActualJoinedPhysicalResourceAndCurrentAuthorityBeforeAndAfterDisclosure',
    'currentHolderMustMatchEveryInputAndBeRecheckedAfterProjection',
    'boundedDistinctExactBindingsAndMissingSourceFailWholeRead',
    'incompleteOrContradictoryShipmentAcceptanceCannotInventAtStation',
    'exactBarcodeResolverNeverReturnsForeignHeldReferenceAndUnknownIsEmpty',
]
REQUIRED[BASE + 'orders.internal.infrastructure.ShipmentNoticeBindingsTests'] = [
    'personalBusinessBindingsReturnOnlyConfirmedGenuineScopeAndExactSourceSubset',
    'currentPhysicalSourceProofAndWholeBindingValidationFailClosed',
    'wholeShipmentMetadataRequiresTheOriginalSourceSubsetAndReturnsAllImmutableParcelsOnly',
]
REQUIRED[BASE + 'workflow.internal.CustomerLinehaulTrackingTests'] = [
    'fullTerminalPageWithoutLookaheadIsValidAndCannotInventAnotherPage',
    'eventCursorReusesRetainedIdentityWithoutPositionDisclosureOrForeignScopeLookup',
    'personalBusinessUseOnlyIndexedSourceAndPreserveExactSubsetCausalOrderAndPrivacy',
    'ownerOrganizationAndCurrentRevocationDenyBeforeAnyReturnedProjection',
    'invalidForeignDuplicateAndUnavailablePagesFailClosedWithoutInventingWholeShipmentState',
    'requiresSameActualReadCommittedTransactionAndNeverActivatesByConstructor',
]
REQUIRED[BASE + 'identity.internal.infrastructure.OnwardPoolVerificationTests'] = [
    'committedDeliveryAllowsOnePoolReadAndPreservesTheOriginalFailure',
    'missingProofOrFailedCheckDoesNotStartAnIndependentPoolRead',
    'poolErrorsStillFailTheRunAndNeverReplaceAnotherError',
]
REQUIRED[BASE + 'identity.internal.infrastructure.DeliveryNoticePublicationProbeTests'] = [
    'onlyOneUnreadFirstPublicationForTheFinalEventPasses',
    'originalFeedAndTransactionOutcomesAreObservedWithoutRetry',
]
REQUIRED[BASE + 'identity.internal.infrastructure.DeliveryNoticeReadProbeTests'] = [
    'failedReplayReportsOnlyTheMatchingAttemptWithoutBodyOrRetry',
    'wrongRequestOrTransportFailureCannotCarryAnEarlierObservationForward',
    'sampleDistinguishesPopulationFromBusinessAndNoticeWorkWithoutInferringCause',
    'onlyBrowserMeServiceFailureIsObservedWithoutIdentifiersAndNeverReplayed',
    'browserFailureSurvivesMissingDiagnosticDirectoryAndDisarmsObservation',
]
REQUIRED[BASE + 'identity.internal.infrastructure.NativeHttpsPreparationTests'] = [
    'preparedMaterialHasPublicBindingsButNoAuthorityOrBusinessCredentials',
    'readyKeepsOriginalDeadlineAndCannotRenewOrSurviveClose',
    'expiredOriginalScopeCannotBecomeReady',
    'changedPreparedPublicBindingCannotBeLoadedAsTheOriginal',
    'legacyConsumerStaysCompatibleAndDeadlineAwareConsumerRejectsMissingDeadline',
    'escapedOrForeignThreadHostCannotExposeCohortCredentials',
    'tripSpecificHostKeepsOriginalDeadlineAndCannotExposeCredentialsAfterProcessOrCallbackEnds',
    'authOnlyHostKeepsOriginalDeadlineOwnerProcessAndClosureWithoutTripContext',
    'owningOpsFrontendKeepsBoundAssetsActualTlsRelayAndClosedWriteBoundary',
    'owningOpsFrontendRejectsStaleEntryBeforeStartupAndLaterBundleChanges',
    'dispatchRequiresOriginalConsumedPreparedArtifactAndLiveDeadline',
    'pickupStartupRequiresExplicitTestRosterRateAndOriginalPolicyWindow',
    'pickupWebOnlyRelaysTheAssignedRequestThenTheVerifiedStationProof',
    'pickupDeviceHandoffStopsBeforeStationOnChangedCohortOrExpiryAndChecksReceipt',
]
SHIPMENT_NOTICE_CONSUMER_UNIT_REQUIRED = {
    BASE + 'workflow.internal.RetainedShipmentNoticesTests': [
        'transferBindingReadUsesOneLiveSourceBracketWithoutNestedRediscovery',
        'transferSourceChangeAcrossOwningReadFailsBeforeAnyRecipientEffect',
        'owningBindingCallbackExpiresBeforeNotificationWorkEvenOnSameTransaction',
        'personalAndBusinessUseOwningSourceReferencesAndLiveIdentityBeforeAnyNoticeEffect',
        'revokedIdentityOrBusinessReadNeverCreatesANewNoticeOrFallsBackToAnotherRecipient',
        'changedSourceScopeForeignEventAndUnavailableIdentityCannotBecomeNotificationAuthority',
        'escapedOrWrongPhysicalProofAndForgedStoredSourceAreDeniedWithoutHumanImpersonation',
        'businessIdentityProofCannotMultiplyInitialOwnerDiscovery',
        'changedInitialOwnerReferenceCannotEscapeTheIdentityCallback',
        'deliveryNoticeUsesOnlyTheFinalGenuineEventAfterEveryImmutableParcelHasCompleted',
        'deliveryRecipientRevocationAndBusinessReadDenialNeverChooseAnotherOwner',
        'deliveryWholeProofExpiresOnReturnAndFailureWithinSameTransaction',
        'deliveryCurrentnessBracketsEachWholeReadWithoutDuplicateAdjacentEventLookup',
        'deliveryMissingForeignOrChangingWholeBindingCannotBecomeNoticeAuthority',
        'deliveryReadinessRequiresALiveSourceEvenOnAnEmptyFeedAndEscapedProofIsInvalid',
    ],
    BASE + 'workflow.internal.ShipmentNoticeReconciliationTests': [
        'aBeforeCommitFailureCannotAdvanceTheCursorAndTheSameRetainedEventIsRetried',
        'restartReplaysFromRetainedZeroAndPollingContinuesWithoutLookahead',
        'malformedFeedAndCallerOwnedTransactionCannotAcknowledgeOrPublishAnything',
        'deliveryCursorCommitsIndependentlyAndRestartsAtZeroWithoutLosingTheOriginalEvent',
        'deliveryFeedValidationAndDispatchOutageCannotAcknowledgeOrSuppressTheOtherNamespace',
    ],
    BASE + 'workflow.internal.ShipmentNoticeConsumerConfigurationTests': [
        'defaultOffAndProductionProfilesCannotCreateTheConsumerOrReconciliationWorker',
        'enabledPolicyStillRequiresALiveSourceProbeAndSelectsOnlyTheSourceBoundInbox',
        'deliveryNoticeIsIndependentlyDefaultOffAndCannotActivateWithoutItsOwningSourcePolicy',
        'enabledDeliverySourceIsProbedEvenForEmptyInboxesAndLivePolicyRemovalFailsClosed',
    ],
    BASE + 'merchant.internal.infrastructure.ShipmentNoticeRecipientsTests': [
        'immutableInitialOwnerDiscoverySurvivesRevocationButCannotAuthorizeCurrentBusinessRead',
        'discoveryStillRequiresExactGenuineSourceScopeAndTheActualPhysicalTransaction',
    ],
}
REQUIRED.update(SHIPMENT_NOTICE_CONSUMER_UNIT_REQUIRED)
REQUIRED[BASE + 'workflow.internal.web.CustomerLinehaulTrackingHttpTests'] = [
    'afterSalesExposesOnlyOwnedEventsAndScopedFreight',
    'afterSalesDeniesBeforeReadingSourcesAndOnLateRevocation',
    'personalAndBusinessProjectionUsesEventCursorAndNeverDisclosesGlobalPositionOrOperationalMetadata',
    'owningResourceDenialPrecedesSourceAvailabilityAndCursorLookupAndRevocationCannotReturnStaleData',
    'queryIdentifiersBodyAndOriginAreClosedBeforeAnySourceRead',
    'sourceFailuresStayUnavailableAndInvalidCursorNeverTurnsIntoAnEmptySuccessfulTimeline',
    'deliveryProjectionUsesCurrentPersonalAndBusinessScopeAndClosedMetadataAllowlist',
    'deliveryProjectionChecksOwningDenialBeforeProviderAndRejectsLateRevocation',
    'deliveryProjectionKeepsMissingSourceAndForeignCursorDistinctFromAnEmptyTimeline',
    'partialDeliveryProjectionNeverClaimsWholeShipmentCompletion',
    'legacyCustomerContextWithoutCompletionProviderStillStartsWithoutDatabaseSideEffects',
]
STATION_ROUTING_UNIT_REQUIRED = {
    BASE + 'orders.internal.infrastructure.StationParcelRoutingReadsTests': [
        'personalAndBusinessKeepHistoricalServiceAndBookedRouteWithoutPrivateData',
        'missingMismatchedEventQuoteOrServiceBindingCannotReturnRouting',
        'currentAuthorityHoldingAndHandlingAreRecheckedAcrossBothOwnerReads',
        'malformedSnapshotFailsClosedWithoutInventingCurrentRouteEligibility',
        'pickupNeedsItsOwnStationEventWithoutChangingBookedDropOffOrReroute',
        'ownerLocalBeanExposesRoutingOnlyWithinMatchingSortingSandbox',
        'tripRoutingIsImmutableOrderedPrivateAndSeparateFromHistoricalIntake',
        'tripRoutingRequiresExactActiveReadCommittedResource',
        'tripRoutingRejectsWholeBatchForInvalidMissingAndForeignBindings',
        'tripRoutingRechecksRevocationAndEveryBindingAfterPricing',
        'tripRoutingRejectsChangedImmutableSnapshotOrTariff',
        'tripRoutingRejectsMalformedSnapshotWithoutPhysicalEffects',
        'tripRoutingDefaultAndIndependentBeanGatesStayFailClosed',
    ],
    BASE + 'pricing.internal.infrastructure.HistoricalTariffServicesTests': [
        'exactHistoricalServiceSurvivesExpiryAndNewPublicationWithoutRepricing',
        'unknownInvalidOrCorruptMetadataNeverUsesCurrentOrHardcodedService',
        'escapedDisabledAndRevokedReadersCannotReturnService',
        'ownerLocalBeanPreservesHistoricalServiceAndRequiresSortingOptIn',
    ],
}
REQUIRED.update(STATION_ROUTING_UNIT_REQUIRED)
STATION_NETWORK_ROUTES = BASE + 'dispatch.internal.infrastructure.StationNetworkRoutesTests'
REQUIRED[STATION_NETWORK_ROUTES] = [
    'currentExactDirectRouteReturnsOnlyVersionedNetworkFactsWithoutWrites',
    'newerFutureVersionDoesNotShadowCurrentButEffectiveOrExpiredSuccessorDoes',
    'foreignRouteServiceDatasetDestinationAndDropOffFailClosed',
    'currentEnvironmentCapabilitiesAndExactExpiryAreRequiredOnBothSites',
    'realPhysicalResourceAndCurrentHeldAccessAreRecheckedAroundRead',
    'candidateCannotReadAnotherHeldOriginOrAcceptMalformedVersion',
    'rerouteOriginalUniqueFinalAndExactAlternativeRetainVersionsWithoutWrites',
    'rerouteConvergingPathsAreAllowedButDistinctOriginalFinalsAreUnavailable',
    'rerouteZeroHopOriginalFinalRetainsItsActualCurrentSiteVersion',
    'rerouteLoopsVisitedDisconnectedAndOverBoundSelectionsCannotReachApproval',
    'rerouteWrongBookedFactsExpiredOrSupersededRegistryCannotReturnClear',
    'rerouteActualWritableReadCommittedAndLiveParcelAndSiteProofAreRequired',
    'rerouteRevocationIsolationAndDatabaseFailureNeverBecomeEmptyPath',
    'rerouteLegacyDefaultAndForeignEnvironmentCannotOpenAConnection',
]

OPERATIONS_COVERAGE_TEST = BASE + 'merchant.internal.infrastructure.OperationsCoverageReadsTests'
OPERATIONS_COVERAGE_REQUIRED = [
    'currentPhysicalReadCommittedReturnsEightMinimalFieldsWithoutWrites',
    'notCoveredAndUnavailableConfigurationRemainDifferentCurrentOutcomes',
    'noTransactionDisabledAndProductionCannotRead',
    'readOnlyRepeatableReadAndForgedIsolationMetadataAreRejected',
    'authorityFailureBeforeOrAfterOwnerQueryNeverReturnsProjection',
    'malformedPrivateContradictoryAndDuplicateSourceFailsClosed',
    'invalidInputAndMissingOwnerFunctionFailWithoutInventingAvailability',
    'existingPublicReaderStillRequiresReadOnlyRepeatableRead',
    'currentResolutionCarriesOnlyCanonicalWindowOnTheOriginalResource',
    'missingExpiredOrContradictoryOwnerValidityFailsClosed',
    'currentResolutionRetainsAuthorityChecksAndLegacyProvidersCannotInventBounds',
    'validityPaginationIsClosedAndUnavailableCoverageHasNoInventedWindow',
]
REQUIRED[OPERATIONS_COVERAGE_TEST] = OPERATIONS_COVERAGE_REQUIRED


STATION_INVENTORY_HTTP = BASE + 'workflow.internal.web.StationInventoryHttpTests'
REQUIRED[STATION_INVENTORY_HTTP] = [
    'unknownDuplicateAndUnsupportedQueriesNeverReachOwner',
    'closedPaginationAndBarcodeValidation',
    'bodyAndDetailQueryRejected',
    'ownerReceivesExactValidatedQueryAndDefault',
    'unavailableOwnerIsNeverEmptySuccessAndForeignDetailIsNotDisclosed',
]
STATION_INVENTORY_PG_REQUIRED = [
    'stationInventoryExplicitFiniteScopePhysicalLifetimeAndRevoke',
    'stationInventoryV57UpgradePreservesAclAndHistory',
]
REQUIRED[IDENTITY_GRANTS] = STATION_INVENTORY_PG_REQUIRED + REQUIRED[IDENTITY_GRANTS]

STATION_SORTING_PG_REQUIRED = ['stationSortingV58UpgradePreservesAllOldAclAndNarrowExecute']
REQUIRED[IDENTITY_GRANTS] = STATION_SORTING_PG_REQUIRED + REQUIRED[IDENTITY_GRANTS]
STATION_MANIFEST_PG_REQUIRED = ['stationManifestCurrentCustodyForwardUpgradePreservesOwnersAclAndHistory',
    'stationManifestEligibleFiltersMovedCustodyBeforeCountAndPaging',
    'stationManifestV59UpgradePreservesAllOldAclAndNarrowExecute']
REQUIRED[IDENTITY_GRANTS] = STATION_MANIFEST_PG_REQUIRED + REQUIRED[IDENTITY_GRANTS]
LINEHAUL_PLANNING_PG_REQUIRED = ['linehaulV60UpgradePreservesAllOldAclAndExactlyThreeRuntimeExecutes']
REQUIRED[IDENTITY_GRANTS] = LINEHAUL_PLANNING_PG_REQUIRED + REQUIRED[IDENTITY_GRANTS]
LINEHAUL_HANDOVER_PG_REQUIRED = [
    'linehaulHandoverV63UpgradePreservesHistoryAndExactlyFiveRuntimeExecutes',
    'linehaulNativeTwoSidedHandoverKeepsHistoryAndRetainsShipmentOccurrences',
    'linehaulIndependentPhysicalCommitsRetainOrderedShipmentFeedAcrossReaderRestart',
]
REQUIRED[IDENTITY_GRANTS][len(LINEHAUL_PLANNING_PG_REQUIRED):len(LINEHAUL_PLANNING_PG_REQUIRED)] = LINEHAUL_HANDOVER_PG_REQUIRED
ORDERS_RESTRICTION_PG_REQUIRED = [
    'ordersDeliveryRestrictionsInitializeFreshPersonalBusinessOnlyAndRollbackAtomically',
    'currentDeliveryReadSourceV71UpgradePreservesExistingAclAndChecksums',
    'currentDeliveryReadSourcesInitializeFreshBookingsAndRejectHistoricalBackfill',
    'ordersDeliveryRestrictionV69FreshUpgradePreservesAclAndHistoricalSources',
]
REQUIRED[BASE + 'orders.api.TerminalDeliveryFactsContractTests'] = [
    'emptyRequestStillRequiresExplicitCurrentSourceAttestation',
    'exactBindingOrderAndImmutableInputArePreserved',
    'duplicateParcelCannotMasqueradeAsTwoDifferentShipmentBindings',
    'boundedBatchCannotBeSilentlyTruncated',
    'presentAndUnavailableNeverSubstituteForVerifiedAbsence',
]
REQUIRED[BASE + 'orders.internal.TerminalDeliveryActivationPolicyTests'] = [
    'disabledFeaturePreservesExistingBookingWithoutSourceMutation',
    'requestedSourceWithMissingPolicyCannotSilentlySkipMandatoryInitialization',
    'requestedSourceRejectsWrongVersionAndOutsideApprovedScope',
]
REQUIRED[BASE + 'orders.internal.infrastructure.TerminalDeliveryBookingProofTests'] = [
    'originalBookingViewKeepsImmutableExactSetAndExpires',
    'privateCommitCheckSurvivesCallbackExpiryAndRejectsPolicyLoss',
    'nonInitialNoneRevisionCannotAuthorizeFreshBookingViewOrCommit',
]

REQUIRED[BASE + 'orders.internal.infrastructure.DeliveryRestrictionReadsTests'] = [
    'disabledAndMissingPolicyNeverBecomeClearOrQueryStorage',
    'unsupportedPolicyVersionFailsClosedBeforeLockOrStorage',
    'issuedAccessAndExactHeldBindingAreRequiredEvenWhenSourceIsUnavailable',
    'viewCannotEscapeItsThreadCallbackOrPhysicalResource',
    'revokedAccessDuringProjectionCannotReturnAnUnavailableSuccess',
    'autoCommitReadOnlySnapshotAndUnjoinedResourcesAreRejected',
    'explicitBlockingDimensionsRemainDistinctWithoutActivatingFutureWriters',
    'invalidNullAndUnapprovedNotApplicableNeverBecomeClear',
    'activationIsDefaultOffAndInvalidPolicyOrProductionFailsClosed',
    'emptyPageAvailabilityAttestsSourcePolicyWithoutInventingHeldBindings',
    'availabilityDisabledMissingIncompatibleAndUnavailableStorageStayClosed',
    'availabilityViewRequiresLiveWritableResourceThreadAndCallback',
    'availabilityRechecksAuthorityAndPolicyBeforeReturning',
    'availabilityRechecksPolicyAndStorageAtCommitWithoutExpiredPublicAccess',
    'legacyProviderPresenceCannotAdvertiseAvailability',
    'tripReadsExistingRevisionWithoutPretendingCurrentSiteHolding',
    'tripRestrictionsPreserveBlockingAndUnavailableSemantics',
    'tripRestrictionViewRequiresExactBindingThreadResourceAndLifetime',
    'tripRestrictionsRejectUnjoinedReadOnlyAndSnapshotTransactions',
    'tripRestrictionsRecheckProofPolicyAndSourceAfterProjection',
    'tripRestrictionCommitKeepsPrivateSourceChecksWithoutExpiredTripAccess',
    'legacyRestrictionProviderCannotAdvertiseTripFacts',
]
LINEHAUL_RECEIVING_PG_REQUIRED = [
    'linehaulReceivingV64UpgradePreservesHistoryAndExactlyFourRuntimeExecutes',
    'linehaulTransportAndPartialReceivingRetainActualHoldersAndOpenDiscrepancies',
    'linehaulV64PhysicalCohortUpgradePreservesCustodyReceiptsAndSourceIdentity',
    'destinationDeliveryFreshPersonalSourceRemainsCompleteThroughBothPhysicalLegs',
    'destinationDeliveryFreshBusinessSourceRemainsCompleteThroughBothPhysicalLegs',
    'linehaulReceivingDamagedSubsetDifferentKeysRevokeAndFiniteExpiry',
]
_at = len(LINEHAUL_PLANNING_PG_REQUIRED) + 1
REQUIRED[IDENTITY_GRANTS][_at:_at] = LINEHAUL_RECEIVING_PG_REQUIRED
REQUIRED[IDENTITY_GRANTS][_at:_at] = ORDERS_RESTRICTION_PG_REQUIRED

REQUIRED[BASE + 'workflow.internal.web.LinehaulReceivingHttpTests'] = [
    'readsRejectAuthorityDuplicateFiltersAndBodies',
    'transportRequiresEmptyBodyOriginalKeyAndCurrentVersion',
    'transportCommandsBindNativeDriverKeyVersionAndRecovery',
    'receivingReferencesAreClosedDistinctBoundedAndCannotChooseAcceptedSet',
    'receivingCommandsAndRecoveryBindOriginalDestinationOpsContext',
    'ownerAndDeferredFailuresStayFiniteAndUnavailableIsNotEmpty',
    'routedTransportBindsNativeContextCapturedRouteOriginalKeyIfMatchAndReplay',
    'routedTransportRejectsMissingAmbiguousCoercedOverflowAndClientAuthorityBeforeFlow',
    'routedTransportSelectorsUseActualSpringMappingsWithoutPlanningOrLegacyFallback',
    'routedReceivingKeepsOriginalKeyVersionAndExplicitCapturedProof',
    'routedReceivingDeniesMissingDuplicateForeignAndCoercedProofBeforeFlow',
    'routedReceivingSpringSelectorsPreserveLegacyAndCurrentSiteSourceSeparation',
]
REQUIRED[BASE + 'workflow.internal.web.LinehaulHandoverHttpTests'] = [
    'readsRejectClientAuthorityDuplicateFiltersAndBodies',
    'originalKeyCurrentVersionAndExactScanAreMandatory',
    'onlyDriverLiteralChecklistCanReachNativeConfirmation',
    'opsConfirmationAndScansBindNativeContextPathKeyAndReplay',
    'ownOriginalKeyRecoveryAndNativeListsPreserveScope',
    'ownerAndDeferredFailuresStayFiniteAndUnavailableIsNotEmpty',
]
REQUIRED[BASE + 'workflow.internal.LinehaulPlanningWorkflowTests'] = ['forwardLoadKeepsLegChecksAndUnavailableReturnProofDoesNotFallThrough',
 'missingCourierLabelWiringCannotInvokeOperationsOnlyOrdersPort',
    'routedCourierDetailUsesWholeExpectedSetInBoundedOrdersBatches',
    'routedCourierDisabledTruncatedAndForeignLabelsStayUnavailable']
REQUIRED[BASE + 'identity.internal.web.ProductionOperationalGuardTests'] = [
    'pickupRevocationAndLookupRequireTestScopeAndBothDispatchFlags',
    'counterRequiresExplicitTestAdmissionForExactlyEightPosts',
    'acceptedPlanningRoutesUseNativeAdmissionAndClearRequestAndSecurityContext',
    'unapprovedTransportOtherPortalAndUnsupportedVerbsCannotReachController',
    'disabledMissingBearerAndRevokedNativeSessionRemainDenied',
]
REQUIRED[BASE + 'workflow.internal.web.LinehaulPlanningHttpTests'] = [
    'unknownDuplicatePaginationAndBodyQueriesNeverReachOwner',
    'originalKeyAndConditionalHeaderAreMandatory',
    'createRejectsClientFactsDuplicatesAndUnsafeVersions',
    'exactCreateUsesOpsContextOriginalKeyAndReplayStatus',
    'reassignmentBindsPathAndExpectedVersion',
    'courierUsesNativeContextAndRejectsCallerDriverSelection',
    'recoveryKeepsOriginalKeyAndUnavailableNeverBecomesEmpty',
    'finiteOwnerErrorsAndDeferredSqlFailuresRemainSafe',
    'routingViewUsesActualSpringSelectionAndKeepsNativeEtag',
    'routingViewRejectsDuplicateForeignAndUnavailableInputs',
]
REQUIRED[BASE + 'dispatch.internal.LinehaulPlanningConfigurationTests'] = [
    'defaultOffAndEachExistingNativeM2GateRemainMandatory',
    'mismatchedEnvironmentProductionLiveOrMissingPostgresNeverEnable',
]
REQUIRED[BASE + 'dispatch.internal.LinehaulOccurrencesConfigurationTests'] = [
    'sourceAndPhysicalFlagsCannotBypassAnyExistingNativePlanningGate',
    'sourceIsUnavailableOutsideTheAcceptedInstallationAndSandbox',
    'lifecycleRequiresItsOwnFlagAndAllReceivingAndNativeSourceGates',
    'routingRetentionNeedsItsOwnFlagWithoutReenablingPhysicalWriters',
    'routingRetentionRejectsProductionMismatchedBindingAndMissingPostgres',
]
REQUIRED[BASE + 'dispatch.internal.infrastructure.LinehaulOccurrencesTests'] = [
    'disabledOrWrongEnvironmentIsUnavailableBeforeAnyConnectionOrQuery',
    'missingOrWrongPhysicalTransactionNeverOpensAnIndependentConnection',
    'queryBoundsCannotBecomeAnUnboundedInternalReader',
    'committedMetadataIsReadOnTheOriginalConnectionWithStablePersistedIds',
    'malformedSourceFailsClosedRatherThanDroppingEventsOrReturningEmpty',
    'databaseFailureIsUnavailableAndNeverAFakeEmptyPage',
    'lifecycleRequiresSeparateDefaultOffFlagAndSamePhysicalTransaction',
    'lifecycleUsesClosedVersionedModesAndSeparateMetadataShape',
    'lifecycleRetainsDistinctTransportCausesForSameMovementAndShipment',
    'lifecycleRejectsInvalidCauseTypesAndExcessDisclosure',
    'lifecycleRejectsSelectorOrderingBoundsAndBrokenPagination',
    'lifecycleRejectsConnectionReplacementAndDatabaseFailure',
    'routingDefaultOffAndForeignEnvironmentNeverOpenConnection',
    'routingRequiresOriginalReadCommittedTransactionAndBoundedSelectors',
    'routingUsesExistingClosedFunctionAndIndependentRetainedGate',
    'routingRetainsDistinctShipmentsAndRevisionsWithoutMergingCauses',
    'routingRejectsMalformedVersionsPhysicalClaimsPrivacyAndIncompleteSets',
    'routingRejectsDuplicateGroupsWrongSelectorsAndBrokenPagination',
    'routingRejectsConnectionReplacementLateIsolationAndDatabaseFailure',
    'legacyImplementationsCannotReportAvailableEmptyRouting',
]
REQUIRED[BASE + 'dispatch.internal.infrastructure.LinehaulHandoverTests'] = [
    'disabledAndForeignEnvironmentCannotOpenAnyConnection',
    'physicalReadCommittedWritableNativeTransactionIsMandatory',
    'scannerCannotInjectMalformedSealOrArbitraryParcelLocator',
    'driverConfirmationRequiresBothAttestationsAndOpsCannotSubmitDriverProof',
    'unsafeVersionsKeysAndMissingCurrentNativeIdentityNeverReachOwnerSql',
    'expiredOrEscapedNativeCallbackCannotBeReplacedByAccountIds',
]
REQUIRED[BASE + 'workflow.internal.web.StationManifestHttpTests'] = [
    'closedFiltersPaginationAndReadBodiesRejectBeforeOwner',
    'exactNativeScopeAndClosedRouteQueryReachReadWorkflow',
    'originalKeyAndExactConditionalHeaderAreMandatory',
    'exactSetJsonRejectsClientFactsDuplicateItemsAndOversizedBodies',
    'createCanonicallyOrdersReferencesAndReplaysSameKeyWith200',
    'sealBindsPathVersionExactSetAndKeepsOwnerRejections',
    'recoveryScopeAndDeferredFailureCodesNeverBecomeEmptySuccess',
]
REQUIRED[BASE + 'dispatch.internal.StationManifestConfigurationTests'] = [
    'ownerBeanRequiresExplicitManifestAndAllExistingSortingGates',
    'productionMismatchedEnvironmentAndNonSandboxNeverEnableManifest',
]
STATION_SORTING_HTTP = BASE + 'workflow.internal.web.StationSortingHttpTests'
REQUIRED[STATION_SORTING_HTTP] = [
    'closedQueriesRejectUnsupportedDuplicateAndInvalidPagination',
    'getBodiesAndForeignDetailQueriesAreRejected',
    'originalKeyAndConditionalVersionAreRequiredAndCanonical',
    'closedBoundedJsonRejectsFactsTamperingAndDuplicateFields',
    'exactNativeContextKeyAndExpectedVersionReachWorkflowAndReplayReturns200',
    'recoveryAndHistoryKeepExactScopeAndClosedCursor',
    'ownerFailuresKeepConflictScopeAndUnavailableDistinct',
]


DESTINATION_RESTRICTION_CHECKS = BASE + 'workflow.internal.DestinationRestrictionChecksTests'
DESTINATION_PHYSICAL_UNIT_REQUIRED = {
    BASE + 'dispatch.internal.infrastructure.DestinationDeliveryFactsTests': [
        'defaultOffAndOtherEnvironmentsNeverAcquireAConnection',
        'actualWritableReadCommittedAndSynchronizationCannotBeForged',
        'missingNativeIdentityAndInvalidQueriesNeverReachOwnerSql',
        'initialIntakeAndReceivedFactsStayDistinctWithoutEligibilityOrBusinessWrites',
        'physicalTotalsCannotHideRowsOrInventAnotherPage',
        'isolatedPickupArrivalRequiresOneLegPerPairAndCannotSupplyDeliveryAuthority',
        'unifiedTestRequiresFinalLinehaulEvidenceForEvenPickupVersions',
        'unknownDuplicateTrailingAndMissingJsonCannotBecomeAValidSource',
        'contradictoryChainReceiptRouteAndVersionMetadataCannotProveHoldings',
        'exactCurrentBindingsAndCallbackLifetimeCannotBeEscaped',
        'authorityLostDuringProjectionPreventsReturningAnyFacts',
        'sourceChangedBeforeCommitCannotValidateTheOldRead',
        'connectionHolderCannotBeReplacedInsideProjection',
    ],
    BASE + 'dispatch.internal.DestinationDeliveryConfigurationTests': [
        'physicalReadIsDefaultOffAndCannotBypassAnyOwningUpstreamGate',
        'physicalReadCannotActivateOnWrongEnvironmentOrProductionProfiles',
    ],
}
REQUIRED.update(DESTINATION_PHYSICAL_UNIT_REQUIRED)
REQUIRED[BASE + 'dispatch.internal.infrastructure.StationIntakeCalendarTests'] = [
    'explicitRoadTestOnlyOpensTheOvernightCounter',
    'standardAndMeasuredShareTheHalfOpenTestCalendar',
]
REQUIRED[BASE + 'workflow.internal.DestinationPhysicalChecksTests'] = [
    'pickupReceivingCannotAuthorizeAnAssignmentEvenAtFinalStation',
    'receivedFinalStationMatchesOriginalBookedServiceAcrossHubOrigin',
    'receivedHubInFinalAreaRemainsIntermediate',
    'intakeWithoutReceivingCannotProveFinalDestination',
    'wrongAreaAndRouteKeepEveryBlocker',
    'persistedAffectedOpenCasesRemainBlocking',
    'missingOrMalformedOriginalSourceRemainsUnavailable',
    'foreignOriginalBindingDeniesBeforeProjection',
    'unboundForeignOrOtherThreadResourceCannotDiscloseFacts',
    'owningViewLosesAuthorityOrHeldBindingBeforeReturn',
    'copiedPhysicalMetadataCannotReplaceTheIssuedView',
    'inconsistentReceiptPathOrCustodyRemainsUnavailable',
    'originalRoutingAccessExpiresAfterProjection',
]
DESTINATION_DELIVERY_PG_REQUIRED = ['destinationDeliveryV68UpgradePreservesOldFactsAndExactlyOneRuntimeExecute']
_at = REQUIRED[IDENTITY_GRANTS].index('linehaulHandoverV63UpgradePreservesHistoryAndExactlyFiveRuntimeExecutes')
REQUIRED[IDENTITY_GRANTS][_at:_at] = DESTINATION_DELIVERY_PG_REQUIRED
# Source-reviewed six closed UnavailableReason values; never infer discovery from XML.
REQUIRED[DESTINATION_RESTRICTION_CHECKS] = [
    'completeExactSourceIsOnlyOneVerifiedPredicateInsideLiveCallback',
    *[f'everyUnavailableReasonStaysUnavailable(UnavailableReason)[{i}]' for i in range(1, 7)],
    'missingProviderAndPolicyNeverCreateACompleteSource',
    'allFourIndependentBlockersAreRetained',
    'policyBlockingPendingCancellationIsNotLost',
    'incompatibleDimensionCannotBecomeVerified',
    'foreignBindingDeniesWholeReadBeforeProjection',
    'otherPolicyOrRevisionCannotClearTheCurrentPolicy',
    'explicitNotApplicableRequiresTheSameCompletePolicySource',
    'authorityLostDuringProjectionPreventsReturningTheResult',
    'holderLostEvenOnUnavailableBranchPreventsReturningTheResult',
    'unboundOrForeignPhysicalResourceCannotReachProjection',
]
DESTINATION_RESTRICTION_AVAILABILITY = BASE + 'workflow.internal.DestinationRestrictionAvailabilityChecksTests'
REQUIRED[DESTINATION_RESTRICTION_AVAILABILITY] = [
    'emptyIssuedPageAttestsSourceWithoutInventingAHeldBinding',
    *[f'everyUnavailableReasonRemainsUnavailable(UnavailableReason)[{i}]' for i in range(1, 7)],
    'missingProviderPolicyAndLegacyImplementationNeverAssertAvailability',
    'otherPolicyAndNullResultCannotAttestTheRequestedPolicy',
    'unboundForeignAndReplacedPhysicalResourcesDenyBeforeProjection',
    'revokedAuthorityPreventsReturningAvailableAndUnavailableResults',
    'sourceInvalidationDuringProjectionPreventsReturningTheResult',
    'availabilityProviderCannotInventABindingOrChangeThread',
]
CURRENT_DELIVERY_FACTS = BASE + 'dispatch.api.CurrentDeliveryFactsTests'
REQUIRED[CURRENT_DELIVERY_FACTS] = [
    'emptyPageStillCarriesBothAuthoritativeSourceAttestations',
    'snapshotMustMatchTheExactRequestedSiteAndBindingOrder',
    'availableNoneIsDistinctFromUnavailable',
    'snapshotRejectsDuplicateBindingsAndMissingSourceRevision',
    'presentTerminalDeliveryRequiresGenuineAttemptAndEventMetadata',
]
CURRENT_DELIVERY_POOL_ELIGIBILITY = BASE + 'dispatch.api.CurrentDeliveryPoolEligibilityTests'
REQUIRED[CURRENT_DELIVERY_POOL_ELIGIBILITY] = [
    'onlyVerifiedNoneForExactBindingIsEligible',
    'activeAssignmentBlocksPoolEligibility',
    'terminalDeliveryBlocksPoolEligibility',
    'bothAssignmentAndDeliveryBlockersAreRetained',
    'unavailableFactsNeverBecomeEligible',
    'availableSnapshotMustMatchTheExactRequestedBindings',
]
DESTINATION_CURRENT_DELIVERY = BASE + 'workflow.internal.DestinationCurrentDeliveryChecksTests'
REQUIRED[DESTINATION_CURRENT_DELIVERY] = [
    'authoritativeNoneIsOnlyOneVerifiedPredicate',
    'allAssignmentAndTerminalBlockersAreRetained',
    'missingProviderKeepsNonemptyAndEmptyPagesUnavailable',
    'emptyPageStillRequiresBothOwningSourceAttestations',
    'everyUnavailableReasonAndNullResultStayUnavailable',
    'foreignSiteAndMismatchedBindingsAreDenied',
    'callbackBeforeIssuedResourceValidationIsDenied',
    'foreignTransactionResourceIsDenied',
    'foreignThreadCannotEnterProjection',
    'lateAuthorityOrHolderLossDeniesEvenUnavailableResults',
    'sourceOrPhysicalPageChangesCannotEscapeProjection',
    'escapedIssuedAccessExpiresWithTheRead',
    'duplicatePhysicalParcelIsDeniedBeforeCallingSource',
    'providerMustInvokeTheProjectionExactlyOnce',
    'detailUsesTheSameIssuedNativeCallerAndExactBinding',
    'missingSourceViewCannotReachProjection',
]


REQUIRED[BASE + 'workflow.internal.DestinationDeliveryEligibilityWorkflowTests'] = [
    'codAcrossCursorChecksSameSiteProofWithoutExposingSibling',
    'missingOrConflictingOffPageSiblingNeverEntersPool',
    'financeLossCannotFallBackToNonCodRestrictions',
    'onlyCompleteClearPredicatesProduceEligibleWithoutAnotherPhysicalRead',
    'assignmentAndTerminalBlockersAreBothRetained',
    'pickupAfterTransportRemainsVisibleButCannotEnterTheDeliveryPool',
    'initialHubDiscrepancyAndEveryOrdersBlockerCannotEnterThePool',
    'immutableBookedDestinationAndPhysicalLegMismatchRemainBlocked',
    'missingHistoricalRowIsUnknownRatherThanClear',
    'knownDiscrepancyIsRetainedAlongsideMissingBookedRouting',
    'emptyReadRequiresBothCurrentAndOrdersSourceAvailabilityWithoutFakeBindings',
    'inconsistentPhysicalPageFailsBeforeReadingAssignmentOrLabelSources',
    'missingCurrentProviderIsNeverAnEmptySuccessfulPool',
    'globalSourceOrPolicyLossFailsTheWholePageRatherThanInventingRows',
    'sourceUnavailableAfterGlobalAttestationStillCannotBecomeRowClear',
    'foreignOrMissingLabelsDenyTheWholeRead',
    'foreignRestrictionBindingIsNotReturnedAsAnotherShipmentsUnknownRow',
    'authorityLossDuringAProjectionDeniesTheEntireResponse',
    'physicalPageMutationCannotEscapeTheNestedSourceProjections',
    'detailUsesTheSameReadAndContainsOnlyOneExactParcel',
    'invalidOrCombinedCursorInputsAreRejectedBeforeAnySourceRead',
]
REQUIRED[BASE + 'workflow.internal.web.DestinationDeliveryEligibilityHttpTests'] = [
    'unknownDuplicateAndBodyAuthorityInputsNeverReachTheReader',
    'pageSizesCanonicalIdentifiersAndExactLookupCannotBeCombinedWithCursor',
    'nativeAdmissionOccursBeforeParameterOrResourceDisclosure',
    'currentIssuedNativeAccessAndExplicitPagingArePassedWithoutActorInput',
    'detailHasNoQueryBodyOrClientAuthorityAndUsesExactNativeScope',
    'finiteFailuresKeepUnavailableDistinctFromAValidEmptyResponse',
]


REQUIRED[BASE + 'workflow.internal.PublicDeliveryMilestonesTests'] = [
    'onlyAllImmutableParcelsYieldOneCoarseDeliveryTimeWithoutPrivateMetadata',
    'partialAndEmptySourcesNeverConfirmWholeDelivery',
    'wrongBindingDuplicatesUnavailableAndUntrustedTransportCannotInventDelivery',
    'exactReadOnlyResourceThreadAndLiveActivationAreMandatory',
    'indexedShipmentPaginationUsesAllParcelsAndNeverScansTheGlobalFeed',
]
# Accepted CUR-06 report-only source/test increment. Retain every existing case.
LINEHAUL_INCIDENT_PG_REQUIRED = [
    'linehaulIncidentReportsUseCurrentNativeAssignmentAndRetainReceivingCustody',
    'linehaulIncidentAssignmentLossAndRevocationKeepDeclarationsPrivate',
    'linehaulIncidentV74UpgradePreservesHistoryAndExactlyThreeRuntimeExecutes',
]
REQUIRED[IDENTITY_GRANTS][0:0] = LINEHAUL_INCIDENT_PG_REQUIRED
REQUIRED[BASE + 'dispatch.internal.LinehaulIncidentReportsConfigurationTests'] = [
    'reportNeedsItsOwnFlagAndCannotInheritTransportOrHandoverActivation',
    'currentEnvironmentProductionAndUnknownPolicyCannotOpenAConnection',
]
REQUIRED[BASE + 'dispatch.internal.infrastructure.LinehaulIncidentReasonTests'] = [
    'acceptsOnlyExplicitBoundedDeclarationsAndCountsUnicodeCodepoints',
    'globalCourierKeyCollisionMapsOnlyItsOwningUniqueIndex',
]
REQUIRED[BASE + 'workflow.internal.web.LinehaulIncidentHttpTests'] = [
    'newReportRequiresOriginalKeyCurrentVersionAndExactlyFourBodyFields',
    'nativeCommandAndRecoveryBindDriverAssignmentVersionAndOriginalKey',
    'historyAndInboxRejectUnboundedOrAuthorityFiltersAndBindSeparateOpsContext',
    'unavailableAndScopeDenialNeverBecomeAnEmptyVerifiedHistory',
    'reportContextHasAnExplicitClosedViewAndNeverConvertsDenialToEmpty',
]

# Narrow owner-thread M0 SDK input hooks, reviewed against actual test source.
CUR01_IDENTITY_HOOK_UNIT = BASE + 'identity.internal.infrastructure.CourierNativeIdentityControlTests'
REQUIRED[CUR01_IDENTITY_HOOK_UNIT] = [
    'refreshCountsOnlyExactPostsAndDistinguishesIncompleteAndDenied',
    'foreignThreadClosedAndExpiredControlsCannotReadCredentialsOrMutate',
    'unavailableOrWrongPrincipalAndNoOpenNativeSessionNeverCauseARevocation',
]
CUR01_IDENTITY_HOOK_PG = 'courierNativeIdentitySdkReusesCustomerAndRevokesOnlyOriginalFiniteGrant'
CUR01_IDENTITY_HOOK_PG_REQUIRED = [CUR01_IDENTITY_HOOK_PG,
    'courierNativeCustomerAuditRetainsMultipleGenuineCohortsInOneExecution',
    "courierNativeAuthOnlySdkHasNoBusinessPrerequisiteAndCleansAfterConsumerFailure"]
REQUIRED[IDENTITY_GRANTS][0:0] = CUR01_IDENTITY_HOOK_PG_REQUIRED

# Owner-accepted handling-r2: every added schema/lifecycle/HTTP/config identity is mandatory.
LINEHAUL_INCIDENT_HANDLING_PG_REQUIRED = [
    'linehaulIncidentHandlingUsesGenuineIamImmutablePolicyQueueAndAtomicReceipts',
    'linehaulIncidentHandlingV75UpgradeAddsOnlyTwoRuntimeExecutesAndPrivatePolicy',
]
_incident_schema_index = REQUIRED[IDENTITY_GRANTS].index('linehaulIncidentV74UpgradePreservesHistoryAndExactlyThreeRuntimeExecutes')
REQUIRED[IDENTITY_GRANTS][_incident_schema_index:_incident_schema_index] = LINEHAUL_INCIDENT_HANDLING_PG_REQUIRED
LINEHAUL_INCIDENT_HANDLING_HTTP = BASE + 'workflow.internal.web.LinehaulIncidentHandlingHttpTests'
REQUIRED[LINEHAUL_INCIDENT_HANDLING_HTTP] = [
    'explicitV2KeepsExactlyFourDriverFieldsAndOriginalOperation',
    'handlingMutationCannotAcceptActorPolicyDeadlineOrUnboundedState',
    'ownStatusIsExplicitAndCannotSelectForeignActorOrOpsNotes',
    'sourceOrAuthorityFailureCannotBecomeEmptyInboxOrAnAcknowledgement',
    'springViewSelectorCoexistsWithStrictLegacyMapping',
]
REQUIRED[BASE + 'dispatch.internal.LinehaulIncidentReportsConfigurationTests'].append(
    'handlingRequiresItsOwnDefaultOffFlagAndNeverOpensAnUnavailableConnection')

def expected_suites(mode):
    return {k: v for k, v in REQUIRED.items()
            if (k in FOUNDATION_ONLY if mode == 'foundation' else mode != 'architecture' or '.architecture.' in k)
            and (k not in TESTCONTAINERS_ONLY or mode == 'postgres')}


def audit_task_c_credentials(credential_file, diagnostics):
    """Fail closed; return only a boolean, never credential or diagnostic text."""
    try:
        path = Path(credential_file)
        if path.is_symlink():
            return False
        secrets = path.read_text(encoding='utf-8').splitlines()
        if not secrets or any(len(value) != 43 or not all(c.isascii() and (c.isalnum() or c in '-_') for c in value) for value in secrets):
            return False
        # Native HTTPS tests keep issued JWT/refresh values separate from the
        # unchanged 43-character database credential registry. Both are audited
        # against every private diagnostic and sanitized artifact passed here.
        native = path.with_name('native-http-secrets.txt')
        if native.exists() or native.is_symlink():
            if native.is_symlink() or not native.is_file() or native.stat().st_size > 65536:
                return False
            issued = native.read_text(encoding='utf-8').splitlines()
            def native_value(value):
                opaque = re.fullmatch(r'[A-Za-z0-9_-]{43}', value) is not None
                jwt_shape = 128 <= len(value) <= 4096 and re.fullmatch(r'[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]{64,}', value) is not None
                return opaque or jwt_shape
            if not issued or len(issued) > 64 or not all(native_value(value) for value in issued):
                return False
            secrets += issued
        # Typed existing-Customer input for the M0 owner-thread SDK. This does
        # not relax the generated database or native JWT/refresh formats above.
        control = path.with_name('native-customer-control-secrets.json')
        if control.exists() or control.is_symlink():
            if control.is_symlink() or not control.is_file() or control.stat().st_size > 65536:
                return False
            def unique(pairs):
                result = {}
                for key, value in pairs:
                    if key in result:
                        raise ValueError('Duplicate control registry field')
                    result[key] = value
                return result
            value = json.loads(control.read_text(encoding='utf-8'), object_pairs_hook=unique)
            if not isinstance(value, dict) or type(value.get('schemaVersion')) is not int:
                return False
            if value['schemaVersion'] == 1:
                if control.stat().st_size > 16384:
                    return False
                records = [value]
            elif (value['schemaVersion'] == 2 and set(value) == {'schemaVersion','kind','controls'}
                  and value['kind'] == 'COURIER_M0_CUSTOMER_CONTROLS' and isinstance(value['controls'], list)
                  and 1 <= len(value['controls']) <= 64):
                records = value['controls']
            else:
                return False
            accounts = set()
            for record in records:
                if not isinstance(record, dict) or set(record) != {'schemaVersion','kind','accountId','login','password'}:
                    return False
                if type(record['schemaVersion']) is not int or record['schemaVersion'] != 1 or record['kind'] != 'COURIER_M0_CUSTOMER_CONTROL':
                    return False
                account, login, password = record['accountId'], record['login'], record['password']
                if (not isinstance(account, str) or re.fullmatch(r'[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}', account) is None
                    or account == '00000000-0000-0000-0000-000000000000' or account in accounts):
                    return False
                accounts.add(account)
                if not isinstance(login, str) or not 3 <= len(login) <= 254 or login != login.strip() or '@' not in login:
                    return False
                if not isinstance(password, str) or not 12 <= len(password) <= 256 or password != password.strip():
                    return False
                if any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in login + password):
                    return False
                secrets.append(password)
        paths = list(map(Path, diagnostics))
        if not paths or any(not p.is_file() or p.resolve() == path.resolve() for p in paths):
            return False
        # Preserve every registered credential check; load each completed diagnostic
        # once rather than once per credential, keeping only one file in memory.
        encoded = tuple(value.encode() for value in secrets)
        for diagnostic in paths:
            content = diagnostic.read_bytes()
            if any(value in content for value in encoded):
                return False
        return True
    except (OSError, ValueError, UnicodeError):
        return False


TASK_C_SUITES = {
    'demo-postgres': BASE + 'demo.PostgresTestcontainersTests',
    'identity-migration': IDENTITY_MIGRATION,
    'identity-grants': IDENTITY_GRANTS,
}
TASK_C_POSTGRES = 'postgres:18.6-bookworm@sha256:afc7e2d441324c0388fa80c3d24f733b4194a4eb7f47dd8ee2b08eb1a24a647c'
TASK_C_RYUK = 'testcontainers/ryuk:0.14.0@sha256:7c1a8a9a47c780ed0f983770a662f80deb115d95cce3e2daa3d12115b8cd28f0'
TASK_C_STAGES = ('reserved', 'observed', 'created', 'verified', 'stopped')
TASK_C_UUID = r'[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}'


def task_c_execution_identity():
    """Bind evidence to this job/attempt; no self-declared artifact-only freshness."""
    if os.environ.get('GITHUB_ACTIONS') == 'true':
        run, attempt, job = (os.environ.get(k, '') for k in ('GITHUB_RUN_ID', 'GITHUB_RUN_ATTEMPT', 'GITHUB_JOB'))
        if not re.fullmatch('[1-9][0-9]*', run) or not re.fullmatch('[1-9][0-9]*', attempt) or not re.fullmatch('[A-Za-z0-9_-]{1,80}', job):
            raise ValueError('Invalid execution identity')
        return f'gha:{run}:{attempt}:{job}'
    local = os.environ.get('TASK_C_EXECUTION_ID', '')
    if not re.fullmatch(TASK_C_UUID, local):
        raise ValueError('Missing execution identity')
    return 'local:' + local


def task_c_record(path, keys):
    """Bounded strict metadata, no aliases/duplicates/partial publications or secret output."""
    info = path.lstat()
    if not stat.S_ISREG(info.st_mode) or info.st_nlink != 1 or info.st_size > 4096:
        raise ValueError('Unsafe evidence file')
    raw = path.read_text(encoding='ascii')
    if not raw.endswith('\n'):
        raise ValueError('Incomplete evidence')
    result = {}
    for line in raw.splitlines():
        key, separator, value = line.partition('=')
        if not separator or key in result or not value or key not in keys:
            raise ValueError('Invalid evidence field')
        result[key] = value
    if set(result) != keys:
        raise ValueError('Missing evidence field')
    return result


def task_c_resource_inventory(evidence, *, identity_only=False):
    """Require all lifecycle stages for the exact suites selected by this runner."""
    path = Path(evidence)
    if path.name != 'task-c-runtime.txt' or path.parent.is_symlink():
        raise ValueError('Invalid evidence location')
    base_keys = {'format', 'execution', 'taskRun', 'session'}
    manifest = task_c_record(path, base_keys | {'suite.' + k for k in TASK_C_SUITES})
    if manifest['format'] != 'task-c-lifecycle-v2' or manifest['execution'] != task_c_execution_identity():
        raise ValueError('Stale or unsupported execution')
    if not all(re.fullmatch(TASK_C_UUID, manifest[k]) for k in ('taskRun', 'session')):
        raise ValueError('Invalid ownership identity')
    if any(manifest['suite.' + k] != v for k, v in TASK_C_SUITES.items()):
        raise ValueError('Unknown or duplicate suite')
    directory = path.with_suffix('.d')
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError('Missing evidence directory')
    selected = {'identity-grants': IDENTITY_GRANTS} if identity_only else TASK_C_SUITES
    expected_files = {suite + '.' + stage for suite in selected for stage in TASK_C_STAGES}
    if {p.name for p in directory.iterdir()} != expected_files:
        raise ValueError('Missing, failed, duplicate or unexpected lifecycle record')
    resource_keys = {'pgContainer', 'pgVolume', 'volumeContainer', 'ryukContainer', 'pgImage', 'ryukImage',
                     'pgLabelRun', 'pgLabelSession', 'ryukLabelRun', 'ryukName'}
    containers, volumes, shared_ryuk = set(), set(), None
    for suite, classname in selected.items():
        facts = None
        for stage in TASK_C_STAGES:
            keys = base_keys | {'suite', 'stage'}
            if stage == 'observed': keys |= {'pgContainer'}
            elif stage in ('created', 'verified', 'stopped'): keys |= resource_keys
            record = task_c_record(directory / (suite + '.' + stage), keys)
            if any(record[k] != manifest[k] for k in base_keys) or record['suite'] != classname or record['stage'] != stage:
                raise ValueError('Lifecycle identity mismatch')
            if stage == 'observed':
                observed = record['pgContainer']
                if not re.fullmatch('[a-f0-9]{64}', observed): raise ValueError('Invalid observed resource')
            if stage not in ('created', 'verified', 'stopped'): continue
            current = {k: record[k] for k in resource_keys}
            if facts is not None and current != facts:
                raise ValueError('Resource substitution')
            facts = current
        if facts['pgImage'] != TASK_C_POSTGRES or facts['ryukImage'] != TASK_C_RYUK:
            raise ValueError('Unapproved image')
        if not all(re.fullmatch('[a-f0-9]{64}', facts[k]) for k in ('pgContainer', 'pgVolume', 'ryukContainer')):
            raise ValueError('Invalid resource identity')
        if (facts['pgLabelRun'] != manifest['taskRun'] or facts['ryukLabelRun'] != manifest['taskRun'] or
                facts['pgLabelSession'] != manifest['session'] or facts['ryukName'] != '/testcontainers-ryuk-' + manifest['session']):
            raise ValueError('Resource ownership mismatch')
        if facts['volumeContainer'] != facts['pgContainer'] or facts['pgContainer'] != observed:
            raise ValueError('Volume/observation binding mismatch')
        if facts['pgContainer'] in containers or facts['pgVolume'] in volumes or facts['pgContainer'] == facts['ryukContainer']:
            raise ValueError('Duplicate suite resource')
        ryuk = tuple(facts[k] for k in ('ryukContainer', 'ryukImage', 'ryukLabelRun', 'ryukName'))
        if shared_ryuk is not None and shared_ryuk != ryuk:
            raise ValueError('Shared reaper identity mismatch')
        shared_ryuk = ryuk
        containers.add(facts['pgContainer']); volumes.add(facts['pgVolume'])
    if shared_ryuk[0] in containers:
        raise ValueError('Resource type collision')
    containers.add(shared_ryuk[0])
    return containers, volumes, manifest['taskRun']


def audit_task_c_cleanup(evidence, docker='docker', timeout=30, *, identity_only=False):
    """Read-only absence audit of ALL suites. No flag/record can authorize deletion."""
    try:
        ids, volumes, run = task_c_resource_inventory(evidence, identity_only=identity_only)
        deadline = time.monotonic() + timeout
        while True:
            def query(*args):
                p = subprocess.run([docker, *args], text=True, capture_output=True, timeout=15)
                if p.returncode:
                    raise OSError('Docker read-only audit failed')
                return set(p.stdout.splitlines())
            containers = query('ps', '-aq', '--no-trunc')
            volumes_now = query('volume', 'ls', '-q')
            owned = query('ps', '-aq', '--filter', 'label=com.elogistic.task-c.run=' + run)
            if not ids.intersection(containers) and not volumes.intersection(volumes_now) and not owned:
                return True
            if time.monotonic() >= deadline:
                return False
            time.sleep(1)
    except (OSError, ValueError, subprocess.SubprocessError):
        return False


def verify(source, output, mode, maven_exit, *, inventory=None):
    problems, seen, rows = [], {}, []
    timings = []
    expected = expected_suites(mode) if inventory is None else inventory
    for path in sorted(Path(source).glob('TEST-*.xml')):
        try:
            suite = ET.parse(path).getroot()
            name = suite.attrib['name']
            if name not in expected or name in seen or suite.tag != 'testsuite':
                raise ValueError('Unexpected/duplicate suite')
            cases = suite.findall('testcase')
            names, counts = {}, dict(tests=len(cases), failures=0, errors=0, skipped=0)
            canonical_cases = []
            for case in cases:
                method = SUREFIRE_NAMES.get((name, case.attrib['name']), case.attrib['name'])
                # Do not publish arbitrary report strings (including secrets in dynamic names).
                if method not in expected[name] or method in names or case.attrib['classname'] != name:
                    raise ValueError('Unexpected/duplicate test')
                status = 'passed'
                if sum(case.find(tag) is not None for tag in ('failure', 'error', 'skipped')) > 1:
                    raise ValueError('Conflicting test outcomes')
                for tag in ('failure', 'error', 'skipped'):
                    if case.find(tag) is not None:
                        key = {'failure': 'failures', 'error': 'errors', 'skipped': 'skipped'}[tag]
                        counts[key] += 1
                        status = tag
                names[method] = status
                rows.append((name, method, status))
                canonical_cases.append((method, case))
            if any(int(suite.attrib[k]) != value for k, value in counts.items()):
                raise ValueError('Inconsistent counts')
            seen[name] = names
            timings.append(suite_timing(suite, name, canonical_cases))
        except (ET.ParseError, KeyError, ValueError, OSError):
            problems.append('Malformed, unexpected or inconsistent Surefire report')
    for name, methods in expected.items():
        actual = seen.get(name, {})
        for method in methods:
            wanted = 'skipped' if (mode == 'h2' and name in PG_ONLY) or (mode in ('h2', 'postgres') and name in FOUNDATION_ONLY) else 'passed'
            if actual.get(method) != wanted:
                problems.append(f'{name}.{method}: required {wanted}')
    if not rows:
        problems.append('No test cases discovered')
    if maven_exit:
        problems.append('Maven returned a nonzero exit code')
    counts = {status: sum(row[2] == status for row in rows)
              for status in ('passed', 'failure', 'error', 'skipped')}
    summary = dict(mode=mode, status='FAIL' if problems else 'PASS', discovered=len(rows),
                   executed=len(rows) - counts['skipped'], **counts, problems=problems)
    destination = Path(output)
    destination.mkdir(parents=True, exist_ok=True)
    (destination / 'summary.json').write_text(json.dumps(summary, indent=2) + '\n', encoding='utf-8')
    (destination / 'performance.json').write_text(
        json.dumps(performance_report(mode, timings, not problems, inventory), indent=2) + '\n', encoding='utf-8')
    safe = ET.Element('testsuite', name=f'CI-{mode}', tests=str(len(rows)),
                      failures=str(counts['failure']), errors=str(counts['error']), skipped=str(counts['skipped']))
    for name, method, status in rows:
        test = ET.SubElement(safe, 'testcase', classname=name, name=method)
        if status != 'passed':
            ET.SubElement(test, status).text = 'See local private diagnostics; raw output is not published.'
    ET.ElementTree(safe).write(destination / 'tests.xml', encoding='utf-8', xml_declaration=True)
    print(f"{mode}: {summary['status']}; discovered={len(rows)}, executed={summary['executed']}, "
          f"passed={counts['passed']}, skipped={counts['skipped']}")
    for problem in problems:
        print(problem)
    return not problems


# Additive Public Tracking inventory; preserve all previous mandatory suites/cases.
REQUIRED[BASE + 'orders.internal.infrastructure.PublicShipmentTrackingTests'] = [
    'retainedProjectionUsesOpaqueOrdersBindingAndOnlyCoarsePublicFields',
    'retainedProjectionRechecksImmutableBaseAndScopeAndCannotTreatSourceOutageAsEmpty',
    'retainedModeRequiresReadOnlyPhysicalReadCommittedAndInvalidReferencesNeverReachSource',
    'genuineShapeProgressUsesExactWholeParcelSetAndNoPrivateFields',
    'partialForeignOrInconsistentSourceFailsUnavailableInsteadOfFalseProgress',
    'publicCredentialNeverDecodesInternalOrLegacyIdentifiers',
    'disabledUnjoinedAndWritableTransactionsCannotReadPublicProjection',
    'referenceDisclosureRequiresExistingOwnerOrBusinessScopeAndRechecks',
    'unapprovedOwnersNeverDiscloseGeneratedReferencesOrReachPublicMilestones',
    'ownerReferenceCannotCrossPersonalAndBusinessEvenWhenHandlingReturns',
    'repeatedReadCannotGenerateReferenceEventCustodyOrFinancialEffects',
    'deliveryVersionPublishesOnlyWholeSetCoarseFactAndPreservesLegacyVersions',
    'deliveryVersionRejectsDuplicateNonfinalAndUnavailableFactsWithoutChangingKnownReferenceBehavior',
]
PUBLIC_RETAINED_UNIT_REQUIRED = {
    BASE + 'workflow.internal.PublicLinehaulMilestonesTests': [
        'indexedCausalPagesReturnOnlyOneGenuineCoarseTimestampWithoutInternalMetadata',
        'malformedForeignDuplicateAndUnavailableSourceCannotPublishPartialOrInventedPublicProgress',
        'exactReadOnlyPhysicalResourceIsMandatoryAndNoSnapshotIsolationIsSilentlyDowngraded',
    ],
    BASE + 'workflow.internal.PublicTrackingReadBoundaryTests': [
    'defaultFoundationBoundaryIsReusedAndRetainedModeNeedsTheExistingSourcePolicy',
    'publicDeliveryActivationNeedsAllExistingSourceGatesAndNeverChangesFoundationDefault',
    ],
}
REQUIRED.update(PUBLIC_RETAINED_UNIT_REQUIRED)
REQUIRED[BASE + 'workflow.internal.web.PublicShipmentTrackingHttpTests'] = [
    'anonymousBodyLookupUsesClosedResultAndPrivateSafeHeaders',
    'insecureForeignMissingAndDuplicateOriginNeverReachSource',
    'extraOwnerFieldsDuplicateKeysOversizeAndQueriesAreRejected',
    'unknownAndUnavailableStayDistinctWithoutLeakingDiagnostics',
]
REQUIRED[BASE + 'demo.PostgresTestcontainersTests'] += ['publicTrackingReferenceFreshUpgradeBackfillImmutablePrivilegesCollisionAndReplay']
REQUIRED[BASE + 'demo.PostgresTestcontainersTests'] += ['shipmentNoticeFreshUpgradeExactAclImmutableDedupStateRollbackAndConcurrency']
REQUIRED[BASE + 'workflow.internal.web.ShipmentNoticesHttpTests'] = [
    'missingOrUnverifiedSourceNeverReturnsAnEmptyInboxOrZeroBadge',
    'personalInboxRechecksIdentityShipmentAndSourceBeforeReadAndMutation',
    'businessRequiresInitialOwnerAndExactFacilityReadNotRoleLabel',
    'foreignRecipientOrganizationAndScopeAreDeniedWithoutStaleData',
    'strictQueriesBodyOriginAndIdentifiersRejectBeforeStore',
    'scopeBoundMetadataAndIdempotentReadDoNotExposeSourceOrPrivateFacts',
]

CUSTOMER_RECIPIENT_UNIT = BASE + 'identity.internal.infrastructure.CustomerRecipientEligibilityTests'
REQUIRED[CUSTOMER_RECIPIENT_UNIT] = ['exactNonemptyBoundedUniqueReferencesAreRequiredBeforeDatabaseUse', 'callerMustSupplyTheActualBoundReadCommittedTransaction', 'readonlyAutocommitAndDifferentIsolationCannotObtainSubjectFacts', 'missingSynchronizationAndUnknownPhysicalResourceFailClosed', 'returnedMetadataHasNoHumanPurposeSessionOrPiiFields']

LINEHAUL_TRANSPORT_UNIT_REQUIRED = {
    BASE + 'dispatch.internal.infrastructure.LinehaulTransportTests': [
        'defaultOffAndNonapprovedEnvironmentCannotOpenAnyConnection',
        'actualWritableReadCommittedPhysicalResourceAndSynchronizationAreMandatory',
        'onlyCurrentAdmittedDriverIdentifiersReachTheOwner',
        'absentIdentityCannotBeSubstitutedByTripOrOperationKey',
        'malformedIdentifiersVersionsAndOperationsAreRejectedBeforeOwnerSql',
        'transportInputsCannotAuthorActorTimeHolderOrReceivingFacts',
        'listBoundsStayFiniteAndRejectZeroCursor',
    ],
    BASE + 'dispatch.internal.LinehaulTransportConfigurationTests': [
        'transportIsDefaultOffAndCannotBypassAnyHandoverOrM2Gate',
        'mismatchedNativePurposeEnvironmentOrProductionProfileStayDisabled',
    ],
}
REQUIRED.update(LINEHAUL_TRANSPORT_UNIT_REQUIRED)

LINEHAUL_RECEIVING_UNIT_REQUIRED = {
    BASE + 'dispatch.internal.infrastructure.LinehaulReceivingTests': [
        'disabledOrNonapprovedEnvironmentNeverAcquiresAConnection',
        'actualWritableReadCommittedAndSynchronizationAreMandatory',
        'destinationAndNativeSessionCannotBeSubstitutedByTripOrOperationKey',
        'revokedNativeProofStopsBeforeOwnerReadOrMutation',
        'scanCannotCarryConfirmationDamageOrCallerHolderFacts',
        'reconciliationAndConfirmationKeepDistinctBoundedExactReferences',
        'staleMalformedKeysVersionsAndUnboundedListsNeverReachOwnerSql',
        'ownReceivingHistoryDoesNotConferPresentHoldingsOrEscapedAuthority',
        'wrongDestinationCausalScanAndInventedHoldersNeverIssueAView',
        'routedHistoryKeepsOriginalTripAndArrivalButDoesNotIssueCurrentHoldings',
        'routedReceivingRejectsForeignReceiverArrivalRevisionAndCoercedSourceBeforeIssuing',
        'routedReceivingCommandRequiresExactBoundedRouteAndOriginalOperationInputBeforeSql',
    ],
    BASE + 'dispatch.internal.LinehaulReceivingConfigurationTests': [
        'receivingIsDefaultOffAndCannotBypassTransportHandoverOrM2Gates',
        'receivingStaysDisabledForEnvironmentMismatchAndProductionProfiles',
    ],
}
REQUIRED.update(LINEHAUL_RECEIVING_UNIT_REQUIRED)

REQUIRED[BASE + 'orders.internal.infrastructure.DeliveryAssignmentLabelReadsTests'] = [
    'immutablePersonalBusinessLabelsPreserveOrderPrivacyAndRecords',
    'foreignMissingUnconfirmedAndDuplicateBindingsDenyWholeBatch',
    'exactHundredIsNotTruncatedAndMalformedOrOversizedBatchesAreRejected',
    'unjoinedWrongIsolationDisabledAndForeignThreadCannotRead',
    'reassignedOrRevokedProofFailsBeforeReturnAndPrivateIssuerChecksCommit',
    'legacyProviderFailsClosedInsteadOfReusingOtherProofFamilies',
]


DELIVERY_ASSIGNMENT_PG_REQUIRED = ['deliveryAssignmentsUseGenuineNativeFreshDestinationAndPreserveCustody', 'deliveryAssignmentV72UpgradePreservesExistingAclAndChecksums']
# Keep the frozen Java source order, including every inherited case.
position = REQUIRED[IDENTITY_GRANTS].index('currentDeliveryReadSourceV71UpgradePreservesExistingAclAndChecksums')
REQUIRED[IDENTITY_GRANTS][position:position] = DELIVERY_ASSIGNMENT_PG_REQUIRED
position = REQUIRED[IDENTITY_GRANTS].index('deliveryAssignmentV72UpgradePreservesExistingAclAndChecksums')
REQUIRED[IDENTITY_GRANTS].insert(position, 'stationDeliveryReleaseUsesNativeTwoPartyExactSetAndPreservesReceipts')
position = REQUIRED[IDENTITY_GRANTS].index('deliveryAssignmentV72UpgradePreservesExistingAclAndChecksums')
REQUIRED[IDENTITY_GRANTS].insert(position, 'stationDeliveryReleaseWorkflowRetainsOriginalNativeResourceAndExpectedNewCustody')
position = REQUIRED[IDENTITY_GRANTS].index('deliveryAssignmentV72UpgradePreservesExistingAclAndChecksums')
REQUIRED[IDENTITY_GRANTS].insert(position, 'stationDeliveryReleaseWorkflowSupportsFreshBusinessWithoutChangingCommercialFacts')
DELIVERY_ASSIGNMENT_UNIT_REQUIRED = {
    BASE + 'dispatch.internal.infrastructure.CurrentAssignmentSourceReadsTests': [
        'baselineIsAuthoritativeOnlyWithExplicitExactInitialRow',
        'deliveredFactPreservesOwningProofAndBlocksPoolIndependentlyOfAssignment',
        'mixedPagePreservesPerParcelFactsAndRejectsReorderedProof',
        'unavailableMissingOrMismatchedTerminalFactsCannotBecomeAbsence',
        'activeAndReassignedFactsComeFromLatestOwningAssignment',
        'staleForeignMissingMembershipAndNullOwnerNeverBecomeNone',
        'revokedNoneRequiresCurrentGenuineRevocationVersion',
        'emptyReadAttestsActualCatalogAndCannotInitialize',
        'escapedViewAndChangedSourceOrConnectionFailThroughCommit',
    ],
    BASE + 'dispatch.internal.DeliveryAssignmentConfigurationTests': [
        'defaultOffCannotAcquireAConnectionOrAuthorizeARead',
        'requestedOnInvalidPolicyOrProductionProfileFailsAtRegistration',
        'livePolicyAndEnvironmentLossFailBeforeDatabaseAccess',
    ],
    BASE + 'workflow.internal.DeliveryAssignmentLoadReadsTests': [
        'wholeCanonicalLoadIsRenderedAcrossEveryHundredItemBatch',
        'courierUsesItsOwnIssuedProofAndDoesNotFallBackToOpsOrHeldReads',
        'missingForeignReorderedOrMalformedLabelsDenyTheWholeLoad',
        'staleAssignmentOrRevokedCurrentnessCannotReturnPartialLabels',
    ],
}
DELIVERY_ASSIGNMENT_UNIT_REQUIRED[BASE + 'workflow.internal.web.DeliveryAssignmentWritesHttpTests'] = [
    'createDelegatesOnlyExactInputInsideTheOriginalNativeContext',
    'forgedUnknownDuplicateTrailingAndOversizedBodiesCannotReachTheWriter',
    'missingKeysAndStaleVersionLocatorsUseClosedHttpPreconditions',
    'versionedReassignmentAndRevocationNeverAcceptActorOrParcelReplacement',
    'admissionAndFiniteErrorsStayDistinctFromUnavailableSources',
]
DELIVERY_ASSIGNMENT_UNIT_REQUIRED[BASE + 'workflow.internal.web.DeliveryAssignmentCandidatesHttpTests'] = [
    'candidateReadUsesOnlyOriginalOpsIdentityAndExactSitePaging',
    'closedCandidateRequestsAndUnavailableNeverBecomeAnEmptyDirectory',
]
DELIVERY_ASSIGNMENT_UNIT_REQUIRED[BASE + 'dispatch.internal.infrastructure.DeliveryAssignmentCandidateProjectionTests'] = [
    'closedMinimalAndEmptyCandidatePagesRemainAvailable',
    'extraFieldsAtEitherLevelAndTrailingDocumentsAreUnavailable',
    'missingRequiredFieldsAndInvalidCandidateIdentityAreUnavailable',
    'duplicateUnorderedAndOversizedPagesAreUnavailable',
    'cursorMustNameLastItemOfCompleteBoundedPage',
]
REQUIRED.update(DELIVERY_ASSIGNMENT_UNIT_REQUIRED)


DELIVERY_ASSIGNMENT_CANDIDATE_UNIT_REQUIRED = {BASE + 'dispatch.internal.infrastructure.DeliveryAssignmentCandidatesTests': ['disabledAndUnsupportedEnvironmentNeverAcquireConnection', 'originalPhysicalConnectionAndResourceRemainMandatoryThroughCommit', 'privateCommitDoesNotCallExpiredPublicNativeContextAndPolicyLossDenies', 'changedPagePrivacyFieldsAndInvalidCursorCannotBecomeAcceptedProjection', 'privateCommitCannotMoveToAnotherThread']}
REQUIRED.update(DELIVERY_ASSIGNMENT_CANDIDATE_UNIT_REQUIRED)


STATION_RELEASE_CONTRACT_REQUIRED = { BASE + 'dispatch.api.StationDeliveryReleaseContractTests': [
    'completeIssuedLoadKeepsTwoHundredAndOneBindingsWithoutTruncation',
    'scanAndManualConfirmationAreSeparateClosedCommands',
    'onePartyConfirmationNeverRepresentsCompletedCustody',
    'exactScannedSetAndCourierConfirmationGateFinalOpsAction',
    'receiptMustKeepExactAssignmentVersionAndCannotAuthorizeLaterWork',
    'invalidOrOverflowingReferenceAndForeignLocatorsAreRejected',
] }
STATION_RELEASE_WORKFLOW_REQUIRED = { BASE + 'workflow.internal.StationDeliveryReleaseCommandsTests': [
    'releaseRequiresEveryParcelOfCodShipment',
    'fullCodReleaseRechecksObligationAndTerminalBeforeWrite',
    'codFinanceAndTerminalFailuresPreventCustodyChange',
    'completedReleaseInitializesExactFailureSourceAndExpiresItsPublicProof',
    'codReleaseNeverInitializesANonCodFailureSource',
    'fullTwoHundredAndOneLoadUsesOriginalPortsAndClosesHeldViewsBeforeMutation',
    'nativeCourierUsesOwnAssignmentReaderWithoutImpersonatingOps',
    'originalInputRecoveryReturnsReceiptWithoutRepeatingSourceWork',
    'unavailableTerminalCannotBecomeNoneOrEligible',
    'deliveredTerminalAndBlockingRestrictionPreventAnyWrite',
    'wrongDestinationCannotReachAssignmentOrCustody',
    'staleVersionOrWrongSiteAreRejectedBeforePhysicalLookup',
    'incompleteOrChangedAssignmentAndLabelsCannotAuthorizeRelease',
    'canonicalLabelMustMatchTheActualScanBeforeWrite',
    'changedPhysicalCustodyVersionCannotReuseAssignmentTimeObservation',
    'physicalPageFromAnotherSiteCannotAuthorizeTheRelease',
    'authorityLossAndResourceSubstitutionDenyTheWholeCommand',
] }
REQUIRED.update(STATION_RELEASE_WORKFLOW_REQUIRED)
STATION_RELEASE_CONTRACT_REQUIRED[BASE + 'dispatch.api.ReleasedDeliveryAssignmentsContractTests'] = [
    'completeCurrentVersionsAreImmutableAndCannotBeAnAssignmentTimeObservation',
    'defaultOffProofCannotOpenConnectionOrNativeDisclosure',
    'immutableSnapshotNeverContainsTerminalOrPodWriteAuthority',
    'issuedProofRejectsAnotherThreadAndEscapedCallbackBeforeAnyNewQuery',
]
REQUIRED.update(STATION_RELEASE_CONTRACT_REQUIRED)
STATION_RELEASE_ADAPTER_REQUIRED = {
    'com.elogistic.backend.dispatch.internal.StationDeliveryReleaseConfigurationTests': ['defaultOffDeniesReadWriteAndRecoveryBeforeAnyConnectionOrNativeAccess', 'requestedOnRequiresEveryAcceptedPolicyAndNeverProduction', 'livePolicyOrEnvironmentLossCannotReachTheDatabase'],
    'com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttpTests': ['opsScanDelegatesExactBindingWithinOriginalNativeContextAndExpiresAccess', 'courierConfirmationUsesOwnAudienceAndCannotRepresentCompletedCustody', 'malformedForgedDuplicateTrailingAndOversizedBodiesNeverReachCommands', 'originalKeyAndStrongNumericIfMatchAreRequiredAndUnambiguous', 'readPathsUseSeparateOriginalAudiencesAndRejectBodiesOrQueryAuthority', 'deniedAdmissionPrecedesParsingAndUnavailableNeverBecomesSuccessfulEmpty']
}
REQUIRED.update(STATION_RELEASE_ADAPTER_REQUIRED)




# Bounded Delivery/POD source/test read projection; fixtures are not genuine completion acceptance.
REQUIRED[BASE + 'orders.internal.infrastructure.CompletedDeliveryOccurrencesTests'] = [
    'disabledSourceCannotReturnSuccessfulEmptyHistory',
    'missingSchemaIsUnavailableForEmptyAndExactEventReads',
    'missingApplicableCatalogIsUnavailableEvenWhenPageIsEmpty',
    'feedShipmentPagingAndExactFindPreserveRetainedOrderingAndBindings',
    'brokenPodOrTerminalCausalityFailsClosedInsteadOfSilentlyHidingAttempt',
    'expiredBlobMetadataDoesNotEraseRecordedTerminalHistory',
    'matchingButUnsupportedEvidenceMimeCannotBecomeSourceProof',
    'queryRequiresOriginalReadCommittedTransactionAndRechecksReadiness',
    'invalidCursorLimitAndSelectorAreRejectedBeforeDatabaseAccess',
    'originalReadonlyProjectionReloadDoesNotWriteOrChangeEventIdentity',
    'terminalReaderDecodesRecordedEventAndNeverInitializesMissingBindings',
    'legacyNoneAndEmptyAttestationDoNotRequireCompletionStorage',
]

REQUIRED[BASE + 'workflow.internal.CourierDeliveryCompletionRegistrationTests'] = [
    'originalProfileRegistersSingleCommandsAndFourRoutesWhileDefaultOffDoesNoExternalIo',
]

REQUIRED[BASE + 'workflow.internal.CourierDeliveryCompletionCommandsTests'] = [
    'destinationRequiresTheSameLiveReleaseAndUnchangedPendingParcel',
    'destinationDeniesOutsideApprovedEnvironmentBeforeReadingOrders',
    'ordersLocksPrecedeFullReleasedProofAndUseCurrentCustodyInsteadOfAssignmentObservation',
    'foreignCourierCannotReadCompletionEvenWithAConstructedReleasedSnapshot',
    'releasedProofCannotSubstitutePhysicalResourceOrCrossThread',
    'discoveryIsOnlyOriginalMetadataAndPermitReturnsAfterBothPublicViewsClose',
    'acceptingOpaqueOriginalPhotoStaysNonterminalAndExposesNoObjectAuthority',
    'substitutedPermitAndMissingAcceptedPodCannotBecomeAcceptedNativeSuccess',
    'explicitCompletionProjectsOnlyCommittedTerminalFactAndRetainsServerReplayReceipt',
    'falseAttestationAndUnavailableOwningSourceNeverInventNoneOrTerminalFacts',
]

REQUIRED[BASE + 'workflow.internal.web.CourierDeliveryCompletionHttpTests'] = [
    'destinationIsExplicitBoundNoStoreAndRejectsMixedOrRepeatedSelectors',
    'getUsesExactTwoQueriesCurrentNativeBindingAndClosedPublicDetail',
    'reserveAndDeliveredUseExactOriginalKeyVersionAndServerReceipts',
    'uploadClosesDiscoveryAndPermitTransactionsBeforeInspectionAndReauthorizesAcceptance',
    'revocationBetweenEachUploadPhasePreventsIoOrAcceptance',
    'malformedDuplicateTrailingForgedOrOversizedJsonNeverReachesWriter',
    'ambiguousHeadersQueriesAndInvalidPreconditionsAreRejectedWithinAdmission',
    'deniedAdmissionPrecedesParsingAndEveryOwningFailureRemainsFinite',
    'platformRejectionOrUnavailabilityCannotAcceptPhotoOrCreateDelivery',
]

REQUIRED[BASE + 'workflow.internal.CustomerDeliveryTrackingTests'] = [
    'partialIsNotWholeShipmentAndFinalAnchorUsesCommitOrderIncludingClockSkew',
    'personalBusinessWireContainsOnlyAuthorizedMilestonesAndReloadIsStable',
    'wrongOwnerAndForeignMerchantDenyBeforeAnySourceOrCursorLookup',
    'missingDisabledOrRevokedSourceCannotReturnSuccessfulEmptyProjection',
    'foreignOrDuplicateParcelAndEventFactsFailClosed',
    'cursorUsesOwnRetainedEventAndNeverExposesGlobalPosition',
    'originalReadCommittedTransactionAndUnchangedOwningScopeAreMandatory',
    'allParcelSummaryUsesBoundedIndexedPagesAndNoReadMutation',
]

REQUIRED[BASE + 'orders.api.CourierDeliveryCompletionsContractTests'] = [
    'deliveryAddressIsBoundedRedactedAndContainsOnlyApprovedFields',
    'completedDeliveryAndEventKeepTheirClosedMetadataProjections',
    'serverReceiptsRejectOriginalKeyWrongTargetAndWrongCommandVersion',
    'nativeProjectionCannotSerializeServerObjectContentOrOpaqueCapabilities',
]

REQUIRED[IDENTITY_GRANTS] += ['courierCompletionThreeTableStoragePreservesAclAndV71InitialHistory']

REQUIRED[BASE + 'orders.internal.infrastructure.CourierDeliveryCompletionAdmissionTests'] = [
    'inactiveOrUnapprovedEnvironmentCannotReadOrWriteMetadata',
    'originalWritableReadCommittedTransactionIsRequiredBeforeSourceUse',
]

REQUIRED[IDENTITY_GRANTS] += [
    'cashierRemittanceRejectsDuplicateClaimsAndLateCounts',
    "courierCompletionPersistsFreshPersonalAfterGenuineRelease",
    "courierCompletionPersistsFreshBusinessAfterGenuineRelease",
    "courierCompletionNativeHttpsPersonalConsumerUsesOriginalReleasedRecords",
    "courierCompletionNativeHttpsBusinessConsumerUsesOriginalReleasedRecords",
]

REQUIRED[BASE + 'orders.internal.CourierDeliveryCompletionConfigurationTests'] = [
    'defaultOffContextRegistersSingleUnavailablePortsWithoutExternalEffects',
    'retainedReadActivationIsIndependentFromStoppedPhysicalWrites',
    'unsupportedEnvironmentPolicyAndExpiredActivationFailBeforeDatabaseUse',
    'reservationLifetimeIsBoundedAndNoReaderActivationCanAuthorizeWrites',
]

REQUIRED[BASE+'orders.api.CourierPodExpiryReadsContractTests'] = [
    'cursorRequiresServerMetadataAndNeverPrintsObjectIdentity',
    'pageIsImmutableBoundedAndCannotAdvanceFromAnEmptySource',
]
REQUIRED[BASE+'orders.internal.infrastructure.CourierPodExpiryAdmissionTests'] = [
    'disabledProductionAndInvalidLimitsNeverOpenAConnection',
    'businessTransactionsCannotIssueOrReauthorizeCleanupCapabilities',
]
REQUIRED[BASE+'workflow.internal.CourierPodRetentionTests'] = [
    'exactOwningObjectsMapToExistingRetentionWithoutDeletingHistory',
    'failedCurrentnessReturnsNoAdvancedCursorAndReplayUsesIdempotentSink',
    'unavailableSourceOrActiveBusinessTransactionNeverCallsFilesystem',
    'scheduledRetentionRetriesTheSameCursorAfterFailureAndRestartsFromZero',
    'scheduledRetentionBackoffAndTransactionDenialNeverStartUnauthorizedIo',
    'retentionScheduleIsDefaultOffAndProductionCannotRegisterItOrTouchPrivateObjects',
    'retentionScheduleRequiresCurrentOwningPolicyAndDoesNotRequireAHumanSessionOrWriter',
]
REQUIRED[BASE+'orders.internal.CourierDeliveryCompletionConfigurationTests'] += [
    'expiryMetadataActivationIsIndependentAndNeverCreatesWorkerAuthorityByDefault',
]

REQUIRED[BASE+'orders.internal.infrastructure.CourierPodExpiryReadsTests'] = [
    'acceptedRetentionUsesItsOwnDeadlineInsteadOfExpiredReservation',
    'boundedCursorAndOriginalRowCurrentnessFailClosed',
    'emptySourceStillRequiresCurrentPolicyAndUnavailableSchemaNeverBecomesEmpty',
]

REQUIRED[BASE + 'dispatch.internal.LinehaulRerouteNetworkConfigurationTests'] = [
    'rerouteGateIsExplicitAndIndependentFromInventoryWrites',
    'rerouteGateRejectsMismatchedSandboxEnvironmentAndMissingPostgres',
]

REQUIRED[BASE + 'dispatch.internal.infrastructure.LinehaulReroutesTests'] = ['disabledAndForeignEnvironmentNeverQueryOrProject', 'invalidSelectorsAndUnsupportedPhysicalTransactionsFailBeforeQuery', 'malformedUnknownIncompleteAndWrongHolderSourcesNeverBecomeUsableContext', 'closedReadUsesOriginalConnectionAndChecksExactParcelAndEverySite', 'escapedCrossThreadChangedPrincipalAndReplacedResourceCannotRetainAuthority', 'privateCommitRechecksNativeSnapshotAfterPublicAccessExpires', 'approvalClosesPrewriteAndRecordedCapabilitiesWhileRetainingPrivateCommitChecks', 'approvalOriginalKeyReplayDoesNotRereadOrMutateBusinessSources', 'approvalExpectedSourceMismatchAndMissingWholePreparationNeverWrite', 'approvalDeniesActorRequestAndPhysicalChangesDuringPreparation', 'approvalRecordedCallbacksRejectWrongThreadEscapeAndLateNativeRevoke', 'approvalMalformedOrForeignReceiptNeverReachesConsumer', 'approvalHistoryRemainsStrictAndRetainsPrivatePageCurrentness', 'approvalDisabledInvalidAndMissingNativeSourcesNeverBecomeSuccess']

LINEHAUL_REROUTE_PG_REQUIRED = ['linehaulRerouteContextUsesGenuineTripCustodyAndOrdersSources','linehaulRerouteApprovalUsesGenuineTripSourcesAndAtomicRecordedReceipts','linehaulRoutedReceivingUsesCurrentEndpointAndExactPartialCustody','linehaulRoutedCompleteReceivingProtectsUnfinishedCarrierFinal','linehaulRoutedReceivingFeedsCurrentPhysicalFacts','linehaulRoutedReceivingV83UpgradePreservesAllOldFactsAndNoRuntimeAuthority','linehaulUnfinishedFinalV84UpgradeChangesOnlyExistingNetworkGuard','linehaulRoutedPhysicalFactsV85UpgradePreservesCurrentAuthorityAndHistory']
REQUIRED[IDENTITY_GRANTS][REQUIRED[IDENTITY_GRANTS].index('linehaulIncidentHandlingUsesGenuineIamImmutablePolicyQueueAndAtomicReceipts'):REQUIRED[IDENTITY_GRANTS].index('linehaulIncidentHandlingUsesGenuineIamImmutablePolicyQueueAndAtomicReceipts')] = LINEHAUL_REROUTE_PG_REQUIRED

REQUIRED[BASE + 'workflow.internal.LinehaulRerouteSourcesTests'] = ['completeTwoHundredParcelLoadUsesBoundedBatchesAndUnsignedPgLockOrder', 'incompleteForeignOrReorderedBookedProjectionCannotStandForWholeSeal', 'unavailableForeignAndBlockingRestrictionDeniesCompletePreparation', 'wholeLoadNetworkPlanChecksEveryParcelAndFreezesOriginalFinal', 'networkSelectionMustMatchEveryShipmentExactlyOnce', 'inconsistentBookedFactsWithinOneShipmentDenyBeforeAnyNetworkRead', 'missingSecondParcelNetworkOrChangedOriginalFinalCannotProducePartialPlan', 'laterRerouteKeepsOriginalFinalAndHistoricalWitnessWithoutRecapturing', 'returnedNetworkMustMatchSelectedLinksContinuityAndFrozenFinal', 'allShipmentsMustUseOneNewEffectiveDirectLeg', 'networkAccessDelegatesOriginalProofAndLateTripChangeDeniesPreparation']

REQUIRED[BASE + 'dispatch.internal.infrastructure.LinehaulRoutedReadsTests'] = ['originalAndReroutedProjectionNeverReplaceOriginalTripRoute', 'malformedForeignCoercedAndIncompleteRouteProofsStayUnavailable', 'wholePageProofAndCursorValidationNeverDropMalformedMembers', 'disabledForeignAndUnsupportedPhysicalReadsNeverQuery', 'nativeDetailUsesClosedModeExactSetAndExpiresPublicCallback', 'lateSourceChangeAndRevokeRemainPrivateCommitDenials', 'changedPrincipalThreadAndPhysicalResourceCannotRetainExpectedProof', 'missingOwnerFunctionAndForeignDriverNeverBecomeCheckedEmpty']

# TEST E local. Add all Finance and Station checks to the unchanged develop inventory.
REQUIRED[BASE + 'dispatch.internal.CodStationConfigurationTests'] = [
    'changedPolicyOrAdmissionCannotKeepTheOriginalBindingAlive',
    'originalPolicyWindowCannotBeExtendedOrUsedAtExpiry',
    'pickupAndPreReleaseFlagsCannotActivateRecovery',
]
REQUIRED[BASE + 'finance.internal.domain.CashierCountReviewTests'] = [
    'alreadyCreditedOrInvalidBalanceRejectsWholeBatch',
    'closeKeepsShortageAndExcessAcrossTwoCouriers',
    'closeRejectsUnexplainedAmountsAndConflictingReceipts',
    'closeRequiresExactLockedSetAndOriginalShiftVersion',
    'closingSeparatesUnconfirmedPossessionFromAcceptedMoney',
    'courierSelectionUsesCashDeskAndOriginalDeliveryVersionSeparately',
    'denominationBreakdownIsCanonicalAndMatchesExplicitConfirmation',
    'denominationErrorsCannotBeHiddenByTheSubmittedTotal',
    'dualStatementsResolveEachPendingCollectionWithoutAcceptingMoney',
    'duplicateObligationOrShipmentUnderAnotherReceiptIsRejected',
    'identicalBatchTotalsCannotHideAShortageAndAnExcess',
    'missingOrSubstitutedStatementsCannotBecomeAnUnknownFinding',
    'missingUnknownOrReusedCollectionsCannotBecomeRemittanceItems',
    'originalSubmissionCanBeMatchedAfterCloseWithoutReopeningTheShift',
    'recoveryDoesNotGuessWhenOriginalRequestOrAllocationHistoryDiffers',
    'rejectsMissingExtraRepeatedOrSubstitutedCountsBeforeAllocation',
    'rejectsSelfCountingAndForeignCourierStationShiftOrRequestVersion',
    'reversedCountsStillMatchTheExactOutstandingReceipts',
    'simulatedNotesPreserveResidualAndCanonicalStorageOrder',
    'staleCourierReviewStopsBeforeSubmissionEvenAtTheSameStation',
    'unapprovedNotesOrPolicyCannotAuthorizeAValidTotal',
    'zeroCountPreservesDebtAndOverflowsCannotProduceAReview',
]
REQUIRED[BASE + 'finance.internal.domain.CashierShiftTests'] = [
    'assignmentReservesResponsibilityButOnlyTheAssignedCashierCanOpen',
    'closureOrNewAssignmentBeforeCommitInvalidatesEarlierReview',
    'concurrentCashierResponsibilitiesCannotOverlapAcrossStations',
    'inclusiveStartExclusiveEndAcrossBusinessMidnight',
    'missingOrInvalidSourceCannotSupplyAuthority',
    'reassignmentRequiresNoMoneyActivityAndANewOpening',
    'shiftAcceptsMultipleIndependentCouriersButNoSelfCounting',
]
REQUIRED[BASE + 'finance.internal.domain.CodCollectionCheckTests'] = [
    'amountAndCurrencyAreExactAndPartialNeverClosesTheObligation',
    'anotherKeyDoesNotReopenAnAlreadyCollectedObligation',
    'changedProofAttemptOrAmountWithOriginalKeyConflicts',
    'changedVersionPolicyOrClientReplacingBothAmountsCannotMatch',
    'deliveryProofAloneCannotStandInForPaymentEvidence',
    'everyBookedParcelNeedsOneDistinctAcceptedPod',
    'foreignShipmentAndDuplicateParcelCannotFormACollection',
    'fullCollectionRequiresMatchingServerTerms',
    'missingEvidenceAndMissingSourceNeverYieldPayment',
    'mixedAttemptCourierOrAssignmentCannotCompleteShipment',
    'partialReleasedLoadCannotAuthorizeCollectionEvenIfItsPodsMatch',
    'rejectsSelfCountingWrongReceiptAndAlreadyCreditedCollection',
    'releaseCannotUseTheStationInitialCustodyVersion',
    'sameKeyAndBindingReplayThePersistedCollectionEvenWithReorderedItems',
    'shortageRetainsTheOutstandingAmountOnlyForThisCollection',
    'singleParcelStillRequiresIndependentCashAcknowledgement',
    'surplusStaysUnallocatedEvenIfAnotherLineIsShortByTheSameAmount',
    'twoPhysicalReleaseMovementsCannotFormOneAssignmentLoad',
    'wrongCourierStationAssignmentReleaseAndCustodyAreRejected',
]
REQUIRED[BASE + 'finance.internal.domain.CodReconciliationDayTests'] = [
    'everyRequiredMilestoneCanDelayTheMatchIndependently',
    'includesLocalStartAndExcludesExactMidnightAtYearEnd',
    'lateEvidenceDoesNotBackdateOrRewriteOriginalTimes',
    'missingEvidenceOrPolicyCannotYieldABusinessDay',
    'rejectsMissingExtraForeignOrDuplicateParcelBindings',
    'usesConfiguredZoneAndNextLocalMidnightInsteadOfFixedDuration',
]
REQUIRED[BASE + 'finance.internal.domain.CodRemittanceComparisonTests'] = [
    'correctionDeniesMissingAmbiguousOrMisdeclaredCash',
    'declarationConflictAndPartialCreditRequireAnIdentifiedDiscrepancy',
    'excessRequiresVerifiedOriginalOwnerAndBoundPredecessor',
    'noInventedZeroOrDisclosureBeforeRecordingAtLocalMidnight',
    'rejectsForeignMerchantCourierRequestAndUnboundCount',
    'rejectsOverCreditWrongDueAndOutOfOrderEvents',
    'retainsOnlyOriginalBoundReceiptsAndRedactsFinancialReferences',
    'sameBatchShortageAndExcessNeverCancelAcrossShipments',
    'shortageRequiresFullDifferenceAndTwoDistinctParticipants',
]
REQUIRED[BASE + 'finance.internal.domain.CodRemittanceReportTests'] = [
    'closeChecksEveryParticipantOnceIncludingDiscrepancies',
    'closeRejectsMissingSubstitutedOrSelfCountedReceipt',
    'cutoffCannotHideForeignEvidenceAndDoesNotCountFutureObligations',
    'matchNeedsExactParcelDeliveryAndNoCurrentBlocksEvenWithCountedCash',
    'midnightEvidenceAndLateClearanceCannotRetroactivelyMatch',
    'oneReceiptCannotCoverTwoRequestsOrPartOfOneBatch',
    'oppositeDifferencesStayVisibleAlongsideAnIndependentMatchedLine',
    'pendingAndDiscrepantRowsSurviveAlongsideAnIndependentMatch',
    'readOnlyStaleRevokedForeignOrAliasedCloserCannotClose',
    'rejectsChangedObligationAndStopsOnArithmeticOverflow',
    'rejectsMissingDuplicatedOrForeignObservationsAndWrongOrganization',
    'rejectsReuseOfShipmentCollectionAndDiscrepancyReferences',
    'separatesConfirmedAbsenceUnsubmittedCashAndLateCountWithoutInventingShortage',
    'snapshotBindsReceiptAndAssignmentEvenWhenMoneyIsUnchanged',
]
REQUIRED[BASE + 'finance.internal.domain.SettlementCalculationTests'] = [
    'bindsClosedSnapshotEligibleSetAndDeductionRevisionRegardlessOfReadOrder',
    'netsOnlyOutstandingApprovedAmountsAndKeepsTheInputsImmutable',
    'preventsZeroOrNegativePayoutWithoutInventingDebt',
    'refusesOverflowInsteadOfWrappingThroughZero',
    'rejectsForeignOrDuplicateChargeAndApprovalReferences',
    'rejectsPrepaidExhaustedHeldAndPreviouslyAllocatedDeductions',
    'requiresExplicitEvidenceAndCompletePeriodMembership',
    'separatesOrganizationHoldFromIndividualHolds',
]
REQUIRED[BASE + 'finance.internal.domain.SettlementPayoutTests'] = [
    'blocksTheApproverAcrossSessionsAndRejectsForeignOrStaleApproval',
    'deniesAccountAliasesAndLateRevocationEvenOnSuccessfulReceiptReplay',
    'distinguishesMissingHistoryFromAuthorizedFirstAttemptAndRejectsNonPositiveAmounts',
    'recoversUncertainResultsOnlyThroughTheOriginalCommand',
    'requiresAnExactIssuedPayoutOperationBeforeAndAfterCheckingPeople',
    'requiresExactPaymentEvidenceAndNeverPaysAgainOnReplay',
]
REQUIRED[BASE + 'finance.internal.domain.SettlementStatementTests'] = [
    'distinguishesZeroFromNegativeAndRejectsCorruptOrRepeatedLines',
    'publishesOnlyShipmentAndChargeReferencesWithMatchingVndTotals',
    'refusesAnotherDeductionProofDespiteIdenticalSettlementAndNet',
    'rejectsStaleOrForeignApprovalAndWrongNet',
    'requiresDefinitiveSuccessBeforeShowingPaid',
]
REQUIRED[BASE + 'finance.internal.infrastructure.CourierCodViewTests'] = [
    'afterDeliveryRequiresExactReceiptAuthorityEvenForOriginalCourier',
    'exactStationReadAndConfirmAreIndependentAndCumulative',
    'failedProjectionCannotLeakALiveView',
    'foreignConnectionAndThreadCannotUseTheView',
    'missingFactsStayUnavailableAndStillRequireDeliveryScope',
    'readsOnlyTheCurrentReleasedAmountAndExpiresAfterProjection',
    'rechecksAccessOnReadAndSourceBeforeReturning',
    'rejectsChangedCustodyVersionForPendingAndRecordedBeforeDisclosure',
    'revocationDuringSourceCheckBlocksAmountAndReceipt',
]
REQUIRED[BASE + 'finance.internal.infrastructure.JdbcCourierCodCollectionsTests'] = [
    'caughtFailureAfterFirstItemStillMarksOuterTransactionRollbackOnly',
    'existingBrokenReceiptCannotAuthorizeNewDelivery',
    'mutationAfterReceiptReadFailsBeforeCommit',
    'readbackDuringWriterCallbackDoesNotAuthorizeNestedRecovery',
    'recordsServerAmountAndTwoItemsOnceAcrossLostResponse',
    'recoveryCannotDiscloseProvisionalCashEvenThroughAnotherReader',
    'refusesDisabledReadOnlyAndMissingAuthority',
    'remittanceRequiresCommittedCollectionBeforeCallingDeliveryEvidence',
    'revocationAfterDeliveryOrReceiptInvalidatesEntireTransaction',
    'sameKeyDifferentPayloadAndSecondKeyCannotCollectAgain',
    'staleObligationIncorrectCashOrForeignPodPreventsCompletion',
]
REQUIRED[BASE + 'finance.internal.infrastructure.CodHistoryTests'] = [
    'oneDeductionForTheWholePeriodOnlyConfirmedSuccessPaysAndUnallocatedCashRemainsSeparate',
    'totalsSpanPagesAndDuplicatesFailClosed',
]
REQUIRED[BASE + 'finance.internal.infrastructure.JdbcCourierCodPendingTests'] = [
    'rejectMixedOwnerScopeOrWrongCashPolicyAndEnforceBothCeilings',
    'personalTermsBindOneScopeForAllParcels',
    'deniesMissingPermissionWrongSiteOrRevocationDuringRead',
    'deniesUnjoinedReadOnlyWrongIsolationAndEnvironmentWrites',
    'dispatchRequiresAnUncollectedObligationThroughCommitWithoutEscapingTheProof',
    'freshObligationRoundTripsTheOriginalQuoteAndExactLoad',
    'lateReceiptRollsBackWithoutReusingExpiredAccess',
    'missingOrCollectedObligationIsNeverPending',
    'partialOrForeignParcelSetNeverDisclosesAmount',
    'quotePolicyMerchantAndOperationMustMatch',
    'refusesUnboundTransactionOrOtherEnvironment',
    'returnsOnlyServerTermsForCompleteAuthorizedLoad',
    'revocationAfterInsertRollsBackBothObligationAndCallingTransaction',
]
REQUIRED[BASE + 'finance.internal.infrastructure.JdbcSimulatedFreightRefundsTests'] = [
    'deniedRevokedOrSelfApprovedExecutionNeverPosts',
    'exactRecoveryCannotReverseTwiceOrExceedOriginalCash',
    'concurrentRefundsCommitOneReceiptAndRejectAnotherApproval',
]
REQUIRED[BASE + 'finance.internal.domain.SimulatedFreightEntriesTests'] = [
    'cashAndOutstandingRefundBalanceAtOneStation',
    'bindsBothSidesToTheSameObligationShipmentQuoteAndAmount',
    'rejectsSelfExecutionForeignReceiptAndStaleOrMissingApproval',
    'rejectsMissingWrongOrExhaustedFreightEvidence',
]
REQUIRED[BASE + 'workflow.internal.CounterStationInputTests'] = [
    'normalizedContactAndRotatedKeyPreserveTheOriginalProof',
    'bindsRevisionOperatorStationRouteAndService',
    'bindsExplicitNullsContactsAndOrderedParcelDetails',
    'onlyVerifiedStandardGoodsProjectToAnonymousPricingFacts',
    'noCounterReadsOrQuotesOutsideTheirOriginalTestTransaction',
    'rejectsPartnerCodMissingProofAndInvalidInputs',
]
REQUIRED[BASE + 'workflow.internal.CounterIntakeDocumentsTests'] = [
    'dispatchMatchesBothLocationsAndRejectsPartialScansAgainstTheOfficialLoad',
    'dispatchChecksConsentAndActorBeforeAnyDocumentRead',
    'dispatchRejectsChangedClerkDuringReceiptLookupBeforeReadingScans',
    'dispatchRejectsPaymentFromAnotherOperationWithoutReadingScans',
    'readsStationAndPartnerDocumentsAfterQuoteExpiryWithoutRepricing',
    'rejectsMissingDuplicateAndForeignBookingParcels',
    'deniesAnotherPartnerAssignmentOperatorOrUnsupportedBookingBeforeQuoteLookup',
    'failsBeforePaymentForUnconsumedExpiredOrRepricedQuote',
    'refusesForeignOriginalKeyPointRevisionAmountOrImpossibleReceiptTime',
    'missingReceiptOrUncheckedProviderNeverPermitsProjection',
    'admissionIsBoundToOriginalThreadResourceAndOneOwnerRead',
    'revokedBeforeReadDuringMissingPaymentOrDuringProjectionAborts',
    'collectsOnlyAgainstConfirmedStationBookingAndConsumedQuote',
    'blocksPartnerWrongAmountMissingConsentAndForeignConsumptionBeforeCollection',
    'collectionFailsClosedOnChangedCommandResourceOrRevocation',
    'uncertainOrMismatchedCashCanOnlyBeRecoveredWithTheOriginalKey',
]
REQUIRED[BASE + 'dispatch.internal.application.CounterIntakeReviewTests'] = [
    'independentlyMatchesBothStaffedCountersWithoutCreatingAGuestOrChargingAgain',
    'foreignPointOrganizationOrReplacedAssignmentStopsBeforeAnyEvidenceRead',
    'missingPartnerBindingOrExpiredStationNeverFallsBackToTheCarrier',
    'missingConsentOrContactAndReusedVerificationNeverReachBookingOrPayment',
    'rejectCodUnverifiedGoodsAndInvalidBookingBeforeReadingCash',
    'quoteMustBeConsumedForThisTransactionCounterShipmentAndAmount',
    'missingOrConflictingCashReceiptStopsBeforePhysicalReview',
    'requireAllAndOnlyTheBookedParcelBindings',
    'revocationWhileLookingUpMissingCashHidesThePaymentResult',
    'missingRepeatedAndEscapedProjectionsCannotAuthorizeAnotherParcelRead',
    'workerThreadCannotReuseTheIssuingThreadsProjection',
    'changedTransactionAndRevocationAbortEvenWithMatchingPayment',
]
REQUIRED[BASE + 'finance.internal.infrastructure.JdbcOriginalCodReceiptsTests'] = [
    'foreignActorOriginalKeyOrEnvironmentNeverReturnsPendingOrSuccess',
    'lostPermissionOrWrongSiteBlocksOriginalRecovery',
    'recoversOneImmutableOriginalReceiptWithPerParcelEvidence',
    'refusesUnboundOrDisabledReceiptRecovery',
    'rejectsForeignPodAndReceiptChangedBeforeCommit',
    'rejectsMissingSwappedOrDuplicatedDeliveryAttemptProof',
    'remittanceBindsOriginalCollectionWithoutBorrowingCourierConfirm',
    'unconfirmedCashOrMismatchedAmountNeverProvesPayment',
]
REQUIRED[BASE + 'finance.internal.infrastructure.ReconciliationJournalTests'] = [
    'earlyCutoffRequiresBothExactOriginsAndTheUnifiedTestComposition',
    'earlyPreviewBindsExactDatabaseTimeAndReplaysOnlyAfterACommittedClose',
    'exactCutoffExcludesLatePodRecordingAndRolledBackPreviewCannotClose',
    'midnightInvalidatesAnEarlyPreviewAndRequiresANewDailySnapshot',
    'unifiedJournalExcludesConfirmedCancellationsAndRejectsConflictingCash',
    'batchSourceNeedsCompleteIndependentOpening',
    'closesEligibleLinesWhenAnotherShipmentIsOnHold',
    'bindsExactCashParticipantsAndRetainsIndependentPendingLinesWithoutClosing',
    'caseAccessBindsPermissionScopeRevisionAndOriginalCommand',
    'closesOnePeriodAndRecoversOnlyTheOriginalReceipt',
    'collectionPreviewSelectsOnlyAnOpenCaseForTheOriginalCourierAndStation',
    'comparesEveryReceiptMemberAndExpiresTheDeliveryCallback',
    'controlRecordingRequiresCurrentIndependentEvidenceThroughCommit',
    'controlRecoveryReturnsOnlyTheOriginalVerifiedDecision',
    'controlReviewersAreIndependentOfCashAndClosingActors',
    'controlVersionsBindDigestIncludingWhenTimeAndAmountAreUnchanged',
    'excessNeedsOwnershipAndCommittedCashierEvidenceBeforeAcknowledgement',
    'excessRequiresCommittedResolutionBeforeCutoffAndCurrentControls',
    'excludesTheWholeReceiptWhenOnePodOrDeliveryIsRecordedAtCutoff',
    'followsOnlyOneRequestAtCutoffAcrossShifts',
    'forbidsReadAdmissionMissingSourcesEmptyActorsAndRevocationDuringCloseReview',
    'honorsSimultaneousBlocksAndTheLastClearanceAtMidnight',
    'keepsOutstandingAmountsSeparateAndSkipsAllocatedOrForeignItems',
    'matchesOnlyTheCorrectedShortageInTheNextPeriodAndReplaysTheSameRoster',
    'midnightHandoverDoesNotReplaceTheOriginalPendingClaim',
    'opensOneLinkedCaseAndNeverAllocatesAShortPayment',
    'previewAndCloseSeeSameInputsButOnlyCloseChecksIndependence',
    'previewRejectsMissingControlsLateRevocationAndConcurrentReceipts',
    'rechecksOutstandingItemsAfterWriteAndRejectsLateRevocation',
    'recoversBothShortageReceiptsAfterClosureWithoutReopeningCount',
    'refusesFutureOrStalePreviewAndRollsBackAnInterruptedClose',
    'rejectsContradictoryCashierBalancesInsteadOfReconstructingThem',
    'rejectsSameAmountReceiptSubstitutionAndRollsBackEvenWhenCaught',
    'rejectsSelfCountAndIncompleteCountEvidence',
    'rejectsUnscopedStaleAndClosedPeriodReads',
    'newBookingPreviewRequiresOneExplicitEvidenceStore',
    'previewUsesCommittedSourceAndSeesRevocationThroughCompletion',
    'requiresBothControlLevelsAndNeverFallsBackToAnOlderDecision',
    'requiresOrdersProofBeforeReportingAnUncollectedShipment',
    'resolverNeedsBothCommittedStepsAndAnIndependentCurrentReviewer',
    'resolvingExcessRequiresExactOriginalPartiesAmountAndOrganization',
    'staleCorrectionProofShiftExpiryAndRevocationRollBackTheCommand',
    'stopsOnIncompleteOrSubstitutedReceiptsAndUnverifiedSources',
]
REQUIRED[BASE + 'finance.internal.infrastructure.SettlementPeriodTests'] = [
    'unifiedFinanceUsesOneJournalAndRequiresExplicitTestActivation',
    'paysOnlyClearShipmentsFromOneThreeItemRemittance',
    'reviewedSettlementPaysTwoDistinctFreightsOnceAndExcludesHeldShipment',
    'approvalRejectsUnverifiedReplacedOrStaleInputsEvenAtSameNet',
    'approvalRequiresExactRevisionActorAndOrganizationEvenForZeroNet',
    'approvalRollsBackOnRevocationAfterAppendOrControlChangeAtCommit',
    'approveCommittedBatchOnceAndRecoverOnlyTheSameCommandUnderLiveAuthority',
    'approvedZeroNetStatementMustNeverHaveAPaymentAttempt',
    'checksExactOrganizationResourceAndCurrentAdmissionAroundTheRead',
    'collectionMustMatchEveryBookedParcelRegardlessOfOrder',
    'deductionRequiresCommittedOriginalAndExactReservationThroughApproval',
    'disabledOrRevokedPostingRollsBackAndDeclineCannotBecomePaid',
    'earlierPartialApprovalCannotFundANewAllocation',
    'failedPayoutPreservesOutstandingAndRejectsMismatchedOrMissingEvidence',
    'financeHistoryIncludesPreparationAndRequiresIndependentProofForFinalState',
    'financeHistoryRejectsWrongDutyLateRevocationAndBrokenChain',
    'freightApprovalRecoversOnlyCommittedOriginalForAuthorizedActorAndContent',
    'freightApprovalRejectsMissingOrStaleBalanceAndRollsBackOnLateChange',
    'freightPreviewDoesNotAdmitApprovalOrReceiptKeys',
    'freightReviewDeniesForeignOrUncommittedChargesAndIncompatiblePolicies',
    'freightReviewRequiresCurrentExactAssignmentAcrossLockAndRead',
    'freightReviewRequiresSeparateCurrentEvidenceFromOneIndependentReviewer',
    'freightReviewReturnsOnlyTheCommittedOriginalAndNeverAuthorizesADeduction',
    'heldShipmentCannotChargeItsFreightAgainstAnIndependentShipment',
    'isolatedHostRequiresUniqueFreightCoverageAndExplicitTestActivation',
    'isolatedHostUsesStoredDigestOneFreightDeductionAndOneCommittedPayoutAcrossSessions',
    'journalBalancesCatchEitherReservedIdentifierAndIgnoreHeldReviewRows',
    'journalBalancesReadTheVerifiedPeriodAndRefuseDuplicatePreparationEvenBeforePayout',
    'journalBalancesRejectMissingOrChangedSourceAndNeverAssumeZeroDeductions',
    'merchantStatementOnlyReportsPaymentWithMatchingIndependentReceipt',
    'merchantStatementRequiresCurrentOrganizationCommittedHistoryAndSameTransaction',
    'merchantStatementUsesFrozenDecisionsAndHidesDraftsAndHeldItems',
    'negativeNetStopsPreparationAndZeroNetHasNoPayout',
    'nextFreightRevisionRequiresExactCommittedSettlementAllocation',
    'payoutIntentIsUniqueAndUnknownResultNeverRetriesAPayment',
    'payoutRecoveryConfirmsOnlyTheOriginalReceiptAndRetainsOneAllocation',
    'payoutRejectsSelfApprovalRevocationStaleDigestOrChangedControlsAndRollsBack',
    'preparationRechecksPeriodHoldAllocationAndSameNetEvidenceSubstitution',
    'preparationRequiresOwnKeyLiveWriterAndAnActiveWritableTransaction',
    'preparationRollsBackWhenTheReceiptFailsOrAuthorityIsLost',
    'prepareStoresOnlyEligibleItemsAndReturnsTheOriginalAfterResponseLoss',
    'readsOnlyMatchedLinesAndAppliesCurrentItemAndMerchantControls',
    'recoverPreparationWithCurrentReadAuthorityNeverReallocatesOrRevealsAnotherReceipt',
    'rejectsExpiredUncommittedOrChangedControlEvenWithTheSameAmount',
    'rejectsOutdatedMerchantAndObligationControlRevisionsEvenWhenNetIsUnchanged',
    'requiresCommittedCompleteClosedPeriodAndOriginalObligations',
    'requiresExplicitAllocationAndDeductionEvidenceBeforeNetCalculation',
    'reviewedFreightRequiresExactCurrentCoverageEvenAfterApproval',
    'sameOrganizationFreightOutsideClosedPeriodCannotReducePayable',
    'settlementReceiptKeepsOriginalIntentPendingUntilIndependentResultIsVerified',
    'settlementReceiptRequiresOriginalActorDigestAndCurrentReadAfterResponseLoss',
    'simulatedPostingRequiresTheOriginalIntentAndRecoversOnceAfterResponseLoss',
    'singleShipmentHostUsesCommittedFreightApprovalAndRechecksTheSameBalanceThroughPosting',
    'zeroNetAndReadOnlyAccessCannotCreatePayouts',
    'zeroNetEarlierDeductionRequiresApprovalButNoPayout',
]
REQUIRED[BASE + 'identity.internal.ProductionFinanceChargesConfigurationTests'] += [
    'cashierCountIsIndependentAndConfinedToTest',
    'cashierJournalRequiresIsolatedTestAndIndependentOptIn',
    'cashierOpeningNeedsSeparateExplicitTestOptIn',
]
REQUIRED[BASE + 'identity.internal.infrastructure.IdentityGrantApplicationTests'] += [
    'isolatedReconciliationStorage',
    'courierRemittanceAndCashierJournalUseDistinctCurrentSessions',
    'businessCodThroughFinalAssignmentWithOriginalReceipt',
    'businessCodBrowserBindsQuoteBookingAndIntake',
    'checkUpgradeOnOriginalCodBooking',
    'emptyRemittanceHandoffCannotCreateAuthority',
    'settlementFreightFresh',
    'settlementFreightUpgrade',
]
REQUIRED[BASE + 'identity.internal.infrastructure.IsolatedHolderIssuerTests'] = [
    'freshPairPerLockedLineAndNoCountOrCrossStationFallback',
]
REQUIRED[BASE + 'identity.internal.infrastructure.NativeCodCohortProofTests'] = [
    'baselineProtectsCodAndUnrelatedAttempts',
    'exactCommercialDelta',
    'exactLabelsAndItems',
    'exactlyOneReceiptForBothCommittedItems',
    'noLoadOrSyntheticPath',
    'sourcePolicyOnly',
]
REQUIRED[BASE + 'identity.internal.infrastructure.NativeCodPreflightTests'] = [
    'independentCaseCannotRenewAnIssuedPolicy',
    'deadlineCannotOutliveEitherGrantOrQuote',
    'differentValidAmountOrObligationCannotSatisfyTheOriginal',
    'expiryAndCohortMismatchFailBeforeRead',
    'noCrossedOrUnverifiedAnchor',
    'noIncompleteOrPreviouslyStartedGroup',
    'pinnedHelpersAndReleasedCourierResponseOnly',
    'readsBothAnchorsThenOriginalNullableGroup',
    'rejectAnotherShipmentOrAnExtendedQuoteBeforeReading',
]
REQUIRED[BASE + 'identity.internal.infrastructure.NativeCodStationTests'] = [
    'beforeAndAfterReleaseMustBelongToSameExactLoad',
    'incompleteOrDuplicateParcelAndWrongScan',
    'observerFailureCannotAdvanceOrRetryAndAClosedLegCannotCollect',
    'originalLoadKeysAreIndependentAndRedacted',
    'recoverBothScansAndConfirmationBeforeStationWrite',
    'rejectMixedOrUnconfirmedDeviceReceiptsAndStopOnFailedLookup',
    'releaseRequiresCurrentCourierAndOriginalReceivingVersions',
    'serializesOnlyWebBindingsInLabelOrderUsingActualVersions',
    'staleOrConflictingPhysicalProof',
    'wrongSiteVersionTripOrCode',
    'readOnlyRecoveryNeverCommitsEvenWhenTheReceiptIsMissing',
    'recoveryRequiresOriginalCreateAndBothReceivedVersionsBeforeDeviceAccess',
    'onwardLegRejectsSameSiteBeforeOpeningSessions',
    'onwardRejectsExpiredWrongShipmentOrSwappedLabelsAndClosesBeforeLogin',
    'beforeDeviceRejectStaleCustodyAndPartialScansEvenWhenBothSidesAgree',
]
REQUIRED[BASE + 'workflow.internal.web.FinanceReviewIngressHttpTests'] = [
    'metadataPublishesAndLooksUpThroughDifferentOwnerMethodsWithReferenceOnlyDisclosure',
    'freightUsesOnlyTheAdmittedBindingAndOriginalReviewForApprovalAndRecovery',
]
REQUIRED[BASE + 'identity.internal.web.FinanceBrowserIssuerTests'] = [
    'unifiedFinanceRejectsRetargetingAliasExpiredAndAmbiguousDuty',
    'reviewAndFreightKeepDifferentResourceKindsKeysAndOriginalRequest',
    'controlsRequireSeparateFiniteRecordAndOriginalReceiptIssuers',
    'routesKeepOrganizationActionOriginalKeyAndCurrentBrowserRequest',
]
REQUIRED[BASE + 'identity.internal.infrastructure.NativeCodFinalLeaseTests'] = [
    'longerBatchNeverExtendsTheFiveDeliveryGrants',
    'batchDelegationRequiresIndependentWebApprovalAndExactBindings',
    'batchCounterRequiresOriginalThreeAssignmentsRealDeviceAndRealDeadline',
    'counterDisplayBindsTheOriginalStationAndOrganizationWithoutChangingOtherAssets',
    'counterDisplayRejectsMissingForeignOrUnresolvedScopeBeforeServing',
    'reviewCoverageDoesNotSubstituteOrConflictWithTheOriginalCodPolicy',
    'reviewStoreUsesTheSameDataSourceAcrossExplicitHostLifetimes',
    'noSecondFinanceAccountOrIncompleteSearch',
    'onlyExpectedSixCounterWritesAndNoNewFinancialTables',
    'remittanceUsesOnlySixAtFinalAndCannotSubstituteCashierOrCourier',
    'grantHandoffOnceAndOnlyAfterAllRevocations',
    'receivingSessionsCannotBeReusedAfterDeliveryGrants',
    'onlyFiveAtOriginalFinalAndExpiryEvenOnObserverFailure',
    'partialProvisionClosesEveryConfirmedGrant',
    'unknownRevokeStillClosesOthersWithoutResubmitting',
    'wrongDeadlineNeverEntersConsumer',
    'invalidActorSiteAndClockDeniedBeforeProvisioning',
    'finalEntryRejectsUnqualifiedOrSharedTargets',
    'delegatedAndroidStillRequiresTheSeparateManualWebOperator',
]
REQUIRED[IDENTITY_GRANTS].insert(
    REQUIRED[IDENTITY_GRANTS].index('sessionRefreshRotatesPredecessorAndPreservesDeadlines'),
    'batchAdminRotatesOnceAfterAccessExpiryWithoutExtendingSession',
)
REQUIRED[BASE + 'identity.internal.web.CashierJournalGuardTests'] = [
    'bothHolderPostsRequireAnExactStationAndOriginalKey',
    'closingOnlyBindsTheOriginalPostStationAndSingleKey',
    'countRequiresCanonicalPostStationOperationAndExactKey',
    'financeRequiresSecureOriginBearerAndSessionBoundCsrf',
    'onlyCanonicalStationJournalPostIsRecognized',
    'openingOnlyBindsTheOriginalPostStationAndSingleKey',
    'rejectsMetadataOutsideReadContractAndNonFinanceContexts',
]
REQUIRED[BASE + 'orders.internal.infrastructure.CodReconciliationDeliveryReadsTests'] = [
    'explicitPreviewHostBindsOneBridgeToBothOrdersReadersAndRechecksReadiness',
    'isolatedCompositionRejectsDuplicateProofAndDisabledOrForeignPolicy',
    'refusesEscapedAccessAndRechecksThePrivateSourceAtCommit',
    'refusesWrongScopeStaleAssignmentOrMissingProof',
    'rejectsALaterDeliveryOrAConflictingGroupBeforeCommit',
    'rejectsIncompleteDuplicateSwappedAndForeignReceiptMembers',
    'requiresExplicitNoneForEveryParcelOfTheOriginalBooking',
    'retainsSeparatePodAndTerminalRecordingTimesOnTheOriginalResource',
]
REQUIRED[BASE + 'orders.internal.infrastructure.CompletedDeliveryOccurrencesTests'] += [
    'originalCodRejectsLostAccessAndChangedProofBeforeCommit',
    'originalCodRequiresEveryParcelAndOriginalGroup',
]
REQUIRED[BASE + 'orders.internal.infrastructure.DeliveryRestrictionReadsTests'] += [
    'modeValidatesBookingAndRestrictionsThroughCommitWithoutInferringFromMissingRows',
]
REQUIRED[BASE + 'orders.internal.infrastructure.PilotLabelTests'] += [
    'businessCodLabelIndicatesCollectionWithoutContactMoneyOrPaymentClaim',
]
REQUIRED[BASE + 'workflow.internal.BusinessCodQuotePolicyTests'] = [
    'personalCodCapsAndExclusivePolicyWindowRemainSeparateFromMerchantTerms',
    'pickupCodNeedsExplicitActivationAndExistingMerchantPermissions',
    'bookingRequiresConsumedSnapshotAndSamePolicyThroughCommit',
    'changingAmountRequiresANewQuoteAndCannotReplaceTheFrozenSelection',
    'deniesOtherMerchantFacilityAndPreparationRevision',
    'disabledTerminalCannotSilentlySkipTheNewCodObligation',
    'expiredBookingProofAndLateFinanceRevocationBlockCodTerms',
    'freshCodMatchesEveryBookedParcelAndTheFrozenAmountOnly',
    'oneDongAndTenMillionAreValidIndependentlyOfShippingFee',
    'policyReplacementOrLateRevocationInvalidatesFreshInsertProof',
    'pricingFreezesIssuedAmountAndRefusesStaleOrForeignPolicy',
    'quoteSnapshotsKeepCodInternalAndLegacyFingerprintInputStable',
    'rechecksEveryCurrentPermissionOnQuoteAndBooking',
    'recordsOnlyFrozenTermsWithBothInitialSourcesInTheLiveCallback',
    'rejectsDifferentBookingOperationConsumptionAndPostBookingVersion',
    'rejectsDuplicateForeignMissingAndChangedBookingItems',
    'requiresAValidUnconsumedDropOffQuoteAndCurrentPolicy',
    'sameMerchantPermissionsCannotSubstituteAnotherQuoteCreator',
    'zeroNegativeExcessAndOverflowSizedAmountsAreRejected',
]
REQUIRED[BASE + 'workflow.internal.CashierJournalWorkflowConfigurationTests'] = [
    'countAndJournalShareOnlyTheStationIssuer',
    'createsExactlyOneWorkflowOnlyOnExplicitSandboxTestProfile',
    'openingCannotEnableJournalOrCountAndAllThreeCanCoexist',
]
REQUIRED[BASE + 'workflow.internal.CodDispatchChecksTests'] = [
    'neverFallsBackOnDisabledEnvironmentOrIncompatiblePolicy',
    'pageAnchorDiscoversInternalSetButNeverAuthorizesOtherParcel',
    'rejectsForeignConnectionAndLossOfSiteAuthorityInsideFinance',
    'wrongOrDuplicateBookingCannotReachFinance',
]
REQUIRED[BASE + 'workflow.internal.CodDispatchConfigurationTests'] = [
    'bindsOneProducerToThreeConsumersWithoutOpeningDatabase',
    'collectionRequiresIndependentOptInCurrentPolicyAndAllIssuers',
    'defaultOffKeepsLegacyConsumers',
    'exactStationRecoveryAndCollectionUseTheSameStationProof',
    'managerAndClosingRequireIndependentTestIssuers',
    'ordersRechecksExactPolicyAndRejectsLateDeactivation',
    'receiptLookupRequiresPostgresIndependentFlagAndStationAuthority',
    'rejectsUnpersistablePolicyTimesBeforePublishingCodAvailability',
    'rejectsWrongEnvironmentDisabledSourceAndInvalidPolicy',
    'remittanceRequiresTestHostAndVerifiedOrdersSource',
]
REQUIRED[BASE + 'workflow.internal.CourierCodConfirmationTests'] = [
    'financeReadsBackBothOrdersOutcomesAndRecoversWithoutNewDelivery',
    'financeUnderpaymentStopsBeforeFirstParcelAndRevocationRollsBackBothDomains',
    'lateFinanceFailureRollsBackCompletedGroupAndParcels',
    'lostAuthorityDuringSecondItemRollsBackEarlierDelivery',
    'missingOrExpiredOrRejectedOrMismatchedProofCannotShrinkLoad',
    'originalReceiptLookupBindsStationLoadAndPolicyThroughCommit',
    'rejectedSecondFinanceAssociationUndoesAllOrdersCompletions',
    'replayedIndividualOperationCannotCreateFreshGroup',
    'stablePreviewHasNoEffectsAndGroupsTwoDistinctV74Completions',
    'unboundReadOnlyDisabledOrStaleAttemptIsRejectedBeforeMutation',
    'verifiesEveryParcelBeforeFirstWrite',
]
REQUIRED[BASE + 'workflow.internal.CourierCodDeliveryTests'] = [
    'acceptedPodMustMatchExactParcelShipmentAndAssignmentVersion',
    'amountPrecedesLastPodAndOnlyTheVerifiedSetProvidesAnAttempt',
    'completedLoadCanOnlyRecoverOriginalAndRechecksPolicyBeforeCommit',
    'groupedLoadOpensOnlyExactReleasedBookingAndRechecksAdmissionBeforeReturn',
    'missingExtraOrForeignBindingCannotProveTheBookedSet',
    'mixedAssignmentChecksEachShipmentAndNeverDowngradesDeniedCod',
    'oneReleaseWithDistinctCustodyVersionsAndReorderedPodsMatches',
    'originalCodMapsSeparateAttemptsAndRefusesForeignResources',
    'originalReceiptDeniesRevocationAndForeignEnvironmentBeforeReturn',
    'originalReceiptRequiresConfirmAndExactCompletedLoadWithoutCurrentCustody',
    'pendingBeforePodUsesOnlyTheSelectedShipmentAndExactReleasedVersions',
    'pendingRequiresAllIssuedBindingsAndOneRelease',
    'previewRejectsSwappedPodsChangedProofAndLateRevocation',
    'receiptProofRejectsForeignScopeWriteAndEscapedThread',
    'rejectsForeignTransactionAndRevocationDuringLastPodRead',
    'releaseProofIsRequiredForEachExactParcel',
    'remittanceChecksTheEntireShipmentAtItsOriginalDeliverySite',
    'revokedOrChangedAssignmentCannotRevealPendingCollection',
    'sameCourierAndPodIdsCannotSubstituteForVerifiedAttempt',
    'staleOrDeliveredParcelCannotAuthorizeNewCollection',
]
REQUIRED[BASE + 'workflow.internal.DeliveryAssignmentGroupsTests'] = [
    'blocksSplitExpandedDuplicateAndForeignGroups',
    'commitsOnlyAfterRoutingFullSelectionAndV71',
    'disabledChecksKeepRestrictionsAndReplayDoesNotRepeatEffects',
    'keepsOrdinaryParcelsInWriterOrderAndChecksEachCodShipmentOnce',
    'rejectsLostAuthorityAndExpiredOrForeignResource',
    'requiresFreshEvidenceForLookupAndEverySelectedParcel',
    'stationMismatchOrTerminalDeliveryPreventsCommand',
]
REQUIRED[BASE + 'workflow.internal.IsolatedHolderAdmissionTests'] = [
    'bothRoutesAreBoundToTheCurrentStationAndOriginalKey',
]
REQUIRED[BASE + 'workflow.internal.ReconciliationDeliveryBridgeTests'] = [
    'forwardsOnlyExactReceiptMembersAndUsesTheLaterTerminalPosting',
]
REQUIRED[BASE + 'workflow.internal.web.CashierAssignmentHttpTests'] = [
    'assignmentRecoversOnlyWithOriginalCommand',
    'assignmentShowsOnlyCandidateAndShiftFields',
    'managerDeniesForgedAndRevokedRequests',
    'managerRequiresIsolatedOperations',
    'reassignmentBindsBothVersions',
]
REQUIRED[BASE + 'workflow.internal.web.CashierCountHttpTests'] = [
    'countConflictAndRevocationNeverDiscloseReceipts',
    'countPreviewAndConfirmationUseIssuedProofs',
    'countRejectsAmbiguousProofTransportAndAmounts',
    'countRequiresIsolatedFinanceConfiguration',
    'recoverOriginalWithoutRepeatingConfirmation',
]
REQUIRED[BASE + 'workflow.internal.web.CashierJournalHttpTests'] = [
    'cashierHolderUsesCloseAuthorityForBothStatementAndReceipt',
    'denyAmbiguousClosePendingFundsAndLateRevocation',
    'journalRequiresSeparateTestOptIn',
    'readsOwnOpenDeskAndPreservesTotalsAcrossPages',
    'rejectsChangedAssignmentForeignRowsAndUnsafeTotals',
    'rejectsUntrustedParametersAndTransportBeforeFinance',
    'reviewAndCloseMatchDeskAndLookupCannotWrite',
    'stationPermissionAndLateRevocationPreventDisclosure',
]
REQUIRED[BASE + 'workflow.internal.web.CashierOpeningHttpTests'] = [
    'openingConfirmationAndLookupAreSeparate',
    'openingOnlyDisclosesCurrentDesk',
    'openingRejectsCallerAuthorityAndAmbiguousRequests',
    'openingRejectsRevocationAndMismatchedResult',
    'openingRequiresIsolatedConfiguration',
]
REQUIRED[BASE + 'workflow.internal.web.CourierCodSubmissionTests'] = [
    'bindsServerLoadAndAcceptedPodsWithIndependentAttestations',
    'lostResponseMatchesOriginalReceiptAndNeverRebindsAChangedRequest',
    'merchantCanProposeOnlyAnIntegralAmountAtQuotation',
    'modeIsScopedNoStoreAndDeniedOnAmbiguousInputOrLateRevocation',
    'nativeAmountAndCollectionRejectExtraFieldsAndNeverReturnBeforeCommit',
    'nativeLookupRequiresExactOriginalSubmissionAndSuccessfulAdmissionCommit',
    'noStoreAmountOnlyOffersAttemptAfterAllPodsAndNeverDisclosesTheInternalLoad',
    'receiptUsesOnlyVerifiedServerFieldsAndCannotExposeKeyOrPrivateEvidence',
    'refusesDuplicateFieldsExtraAuthorityAndAmbiguousHeaders',
    'rejectsChangedVersionForeignOrRepeatedParcelAndPod',
    'rejectsUnderpaymentOverpaymentAndInexactVnd',
]
REQUIRED[BASE + 'workflow.internal.web.CourierRemittanceReceiptHttpTests'] = [
    'endpointRequiresIsolatedExplicitOptIn',
    'foreignOrMismatchedOriginalNeverDisclosesExistence',
    'holderReceiptRequiresSubmitAndReturnsOnlyOwnStatement',
    'holderRoutesStayOffWithoutDedicatedTestFlag',
    'incompleteForeignOrUnsafePreviewIsNeverDisclosed',
    'originalRequestRecoversOnlyOwnedPendingAndCountedFields',
    'rejectsAmbiguousCommandsAndUntrustedApprovalBeforeFinance',
    'rejectsQueryDuplicateKeysAndUntrustedFieldsBeforeLookup',
    'reviewsExactSelectionAndSubmitsOriginalOnlyAfterCommit',
    'selectionRejectsForgedFieldsInvalidCursorAndForeignPage',
    'selectionRequiresSeparateExplicitOptInInTestOnly',
    'selectionSeparatesShiftDiscoveryFromOwnedItemsAndPreservesCursor',
    'stationGrantsSessionAndLateRevocationProtectEveryResponse',
    'submissionRequiresBothFlagsAndIsolatedNativeProfile',
    'submitAdmissionProtectsPreviewAndReplayEvenWithOriginalKey',
]
REQUIRED[BASE + 'dispatch.internal.infrastructure.OperationsPickupSummaryTests'] = [
    'countsCurrentUnassignedSlotsAcrossFilteredWindows',
]
REQUIRED[BASE + 'workflow.internal.ShipmentJourneyTests'] = [
    'mixedParcelQueuesMatchListAndRespectLocalRights',
    'onlyPhysicalReceiptConcludesReturnAndCustomerCannotSeeOperationalFields',
    'rechecksCurrentAuthorityAndRejectsMissingOrInconsistentSources',
]
REQUIRED[BASE + 'workflow.internal.OperationsDashboardTests'] = [
    'countsAcrossAllPagesAtTheirNativeGrain',
    'missingPermissionsAndUnavailableSourcesNeverBecomeZero',
    'siteReadRejectsForeignChangedAndExpiredScope',
]
REQUIRED[BASE + 'workflow.internal.web.MerchantStatementHttpTests'] = [
    'personalAdmitsVerifiedSubjectOnlyAndRejectsOrganizationOrAnotherAccount',
    'historyRequiresAllThreeOrganizationWideScopesAndRejectsSubstitution',
    'shipmentRequiresBothCurrentScopesAndExactDocument',
    'distinguishesAbsenceFromUnavailableAndExpiresScopedReader',
    'hidesSubstitutedDocumentAndDoesNotLeakFailureDetails',
    'limitsRegistrationToExplicitTestAndSandbox',
    'omitsFinancialLinesOnListAndReturnsOnlyExactReferencesOnDetail',
    'rejectsQueryWrongOriginDuplicateAndTrailingInputBeforeAdmission',
]
REQUIRED[BASE + 'workflow.internal.web.MerchantStatementReadTests'] = [
    'admitsOnlyExplicitOrganizationWideStatementRead',
    'rejectsWrongOrganizationAndSubstitutionWithUniformDenial',
    'withholdsResultOnRevocationOrMembershipChangeDuringRead',
]
REQUIRED[BASE + 'workflow.internal.web.NonCodCollectionModeTestHostTests'] = [
    'defaultOffAndNoMixedCodConfiguration',
    'onlyExactReleasedNonCodReturnsFiveFieldsAfterCommit',
    'rejectsCodMissingReleaseWrongBindingAndLateRevocation',
]
REQUIRED[BASE + 'workflow.internal.web.ReconciliationReceiptHttpTests'] = [
    'previewOnlyDisclosesTheServerCutoffAndRejectsCallerSelectedTime',
    'blocksAmbiguousSelectorsAndCallerSuppliedAuthorityBeforeLookup',
    'blocksInvalidPageAndDisallowsSupplyingReceiptKeysToHistory',
    'closeNeverAcceptsCallerTotalsDuplicateKeysQueryOrInvalidAuthorization',
    'closeNeverReportsSuccessAfterRevocationFailureOrReceiptMismatch',
    'closeRequiresItsOwnGateAndReturnsOnlyTheBoundReceipt',
    'controlRecordAndRecoveryUseDifferentProofsAndNeverPublishCaseEvidence',
    'controlTransportRejectsDecisionsScopeAndAmbiguousInputsBeforeIssuance',
    'correctionBindsEachChannelToTheExactCaseStepAndRecovery',
    'correctionRejectsUntrustedChannelsAndAmbiguousInputsBeforeIssuer',
    'courierCanLocateByCollectionWithoutInventingOrDisclosingACase',
    'discardsLateRevokedResultAndDistinguishesConflictFromUncertainty',
    'historyReturnsOnlyScopedRowsAndPreservesMissingAmounts',
    'previewHasAnIndependentOptInAndOnlyDisclosesTheSelectedDaysSummary',
    'previewRejectsCallerEvidenceWrongScopeAndRevocationWithoutReturningData',
    'readsOriginalReceiptWithoutExposingAuthorityOrRoundingMoney',
    'refusesForeignOrMatchedExceptionsStaleCursorAndRevocation',
    'rejectsContradictoryCashEvidenceAndPreservesActualZeroAndOverage',
    'rejectsUnbalancedTotalsAndEmptyContinuationWithoutLeakingRows',
    'requiresExplicitOptInAndSandbox',
    'resolvingACaseUsesDedicatedAdmissionAndOnlyRecoversByOriginalKey',
]
REQUIRED[BASE + 'workflow.internal.web.SettlementPreviewHttpTests'] = [
    'approvalBindsPreparationAndReturnsNoPayoutOrActorDetails',
    'approvalRejectsInjectedAuthorityMoneyAndInvalidPredecessors',
    'disabledUnlessExplicitlyConfiguredInSandboxTest',
    'financeHistoryRequiresSeparateFlagStrictInputAndCurrentReadScope',
    'financeHistoryReturnsFrozenAllocationsAndReceiptReferencesOnly',
    'isolatedSettlementReadCannotDowngradeAKeyedCommand',
    'originalSettlementReceiptUsesReadAndNeverExposesCommandMaterial',
    'payoutRequiresApprovedPredecessorAndDoesNotConvertIntentToSuccess',
    'preparationRefusesClientTotalsAndInvalidKeysBeforeAdmission',
    'preparationUsesKeyedDutyAndReturnsOnlyBoundPreparedReceipt',
    'rejectsClientMoneyKeysInvalidDaysAndDuplicateInputBeforeLookup',
    'requiresOriginalSessionAndWithholdsAllTotalsOnLateDenial',
    'returnsOnlyServerTotalsAndExactStringsEvenForNegativeNet',
    'settlementReceiptRejectsUnboundCommandsAndForeignResults',
    'stopsOnWrongScopeWrongDayOrMissingSourceWithoutDisclosure',
]

# V5 Pickup composition: finite reviewed source cases, never discovered from runtime reports.
PICKUP_BOOKING_PG_REQUIRED = [
    'pickupRevisionV88PreservesLegacyAclAndRejectsUnboundWrites',
    'pickupStorageV89PreservesIntakeAndRejectsUnboundEvidence',
    'pickupBookingUsesGenuineHttpsBrowserAndPostgres',
    'pickupBookingV88BindsBothOwnersAndRollsBackIncompleteHistory',
]
_at = REQUIRED[IDENTITY_GRANTS].index('linehaulIncidentHandlingUsesGenuineIamImmutablePolicyQueueAndAtomicReceipts')
REQUIRED[IDENTITY_GRANTS][_at:_at] = PICKUP_BOOKING_PG_REQUIRED
PICKUP_COMPOSITION_REQUIRED = {
    BASE + 'dispatch.internal.infrastructure.PickupRecommendationTests': [
        'mostRemainingWinsOnlyOnCompletePagesAndNeverChangesLockOrCursorOrder',
    ],
    BASE + 'dispatch.internal.PickupAssignmentHistoryConfigurationTests': [
        'missingSwitchOrRequiredProfileDoesNotRegisterHistory',
        'exactlyOneHistoryFactoryWithoutStationOrCourierCommands',
        'invalidOrAmbiguousDeploymentFailsBeforeDatabaseAccess',
        'missingOwningOrdersSourceDoesNotPublishPickupPorts',
        'oneCourierShiftCountsOnlyExplicitServiceRevisionsInTheSameStationWindow',
        'changedPolicyOrEnvironmentRevokesExistingHistory',
    ],
    BASE + 'dispatch.internal.PickupReceivingConfigurationTests': [
        'stationBeanDefaultsOffAndNeedsTheOrdersSource',
        'policyOrEnvironmentDriftDisablesTheOriginalScope',
    ],
    BASE + 'orders.internal.infrastructure.PickupBookingSnapshotTests': [
        'combinedCodAndPickupKeepPrivateProofsAndNeverQualifyAsOrdinaryDelivery',
        'privatePersonalAndBusinessSnapshotsRoundTripWithoutPublicDisclosure',
        'dropOffJsonStaysClosedAndOnlyExplicitPickupChangesFingerprintInput',
        'ambiguousMethodSubstitutedOriginAndMissingFeeAreDenied',
    ],
    BASE + 'orders.internal.infrastructure.PickupRequestViewTests': [
        'courierSummaryRequiresTheSameLiveAssignmentWithoutLoadingAnAddress',
        'courierDetailBindsOpenAssignmentAndRechecksBeforeReturning',
        'courierDetailRejectsMissingProofWrongPurposeAndClosedAssignment',
        'courierDetailDeniesLateClosureAndIncompleteSources',
        'pickupAddressIsMinimalStrictAndRedacted',
        'assignedSlotsPreserveOrderAndSharedSlotMultiplicity',
        'loadRejectsIncompleteOrReorderedSourceAndDuplicateRevision',
        'loadChecksCompleteScopeEvenWhenEmptyAndRechecksRevocation',
        'loadCannotMixCourierOrStationOrEscapeChangedPolicy',
        'stationConfirmationBindsOriginalOccurrenceAndExactCurrentLoad',
        'stationConfirmationRejectsInvalidIdsTimesAndCrossShipmentSubstitution',
        'rescheduleKeepsOriginalHistoryAnchorSeparateFromAssignableSlot',
        'bookedRouteRequiresLiveScopedViewAndNeverRunsForReceiptRecovery',
        'bookedRouteRejectsSubstitutedOrMissingSourceAndRechecksRevocation',
        'onlyLiveAssignmentAndCollectionViewsCanResolveOriginalBooking',
        'staleOrCancelledRequestsNeverAuthorizeScansOrBypassRevocation',
        'rejectsMismatchedRequestOrStationBeforeDisclosure',
        'recordedScansMatchOnlyExactLabelsAndNeverReplaceRawScans',
        'recordedChecksEnforcePurposePhysicalResourceThreadAndLifetime',
        'recordedChecksRejectChangedAuthorityOrSourceBeforeReturning',
        'verifiedCollectionMatchesBothOriginalLabelsBeforeCustody',
        'rejectsForeignShipmentSubstitutionAndNonCanonicalBarcodesUniformly',
        'assignmentReceivingAndOlderViewsDoNotGrantScanAuthority',
        'receivingMatchesExactBookingLabelsWithoutUsingCollectionAuthority',
        'receivingRejectsMismatchedScansWithoutRevealingOtherBookings',
        'receivingRequiresLiveAuthorityUnchangedSourceAndSameTransaction',
        'onlyOriginalResourceThreadAndCallbackCanCheckALabel',
        'lateRevocationAndChangedSourceAbortAndCloseTheView',
    ],
    BASE + 'orders.internal.infrastructure.PilotLabelTests': [
        'stationLabelsIdentifyTheCounterWithoutClaimingPaymentOrPickup',
        'pickupLabelsKeepBarcodesAndNeverInferDropOffOrExposeSlot',
    ],
    BASE + 'pricing.internal.PickupPolicyConfigurationTests': [
        'noImplicitFreeRateOrUnboundedValidity',
        'missingPrerequisiteOrMixedEnvironmentCannotEnablePickup',
    ],
    BASE + 'pricing.internal.domain.PickupQuoteSnapshotTests': [
        'continuousTestPickupCanIssueAndConsumeUntilSlotEndWithoutExtendingTheRate',
        'onlyTestRoadPolicyFollowsPublicationForSameServiceAndWindow',
        'currentCoverageAndHistoricalFeeMustBothMatchForConsumption',
        'missingAmbiguousAndMismatchedPickupNeverFallBackToDropOff',
        'explicitZeroUsesTheOriginalTransportTariff',
        'missingPolicyOrAmountNeverMeansFree',
        'cannotReplaceTheIssuedVersionEvenAtTheSamePrice',
        'issuanceBindsServiceTariffAndHalfOpenInterval',
        'hypotheticalRateIsAddedOnceAndCannotOverflow',
    ],
    BASE + 'workflow.internal.CourierPickupConfigurationTests': [
        'pickupEndpointsAndProvidersDefaultOff',
        'readerDoesNotPublishCommandsAndCommandDoesNotPublishReader',
        'combinedCourierHasOneOfEachPortAndNoDispatcher',
        'invalidNativeScopePreventsStartup',
        'liveFlagAndPolicyLossDenyBeforeReadingTasksOrResolvingKeys',
    ],
    BASE + 'workflow.internal.FreshPickupBookingTests': [
        'linksOrdersRequestToBothDeliveryBaselinesAndExpiresItsProof',
        'rejectsLostExclusiveRequestLockBeforeDispatch',
        'requiresExactFreshOperationBeforeAnyBaseline',
        'rejectsMissingOrSubstitutedRequestCallback',
        'lateRevocationAbortsTheEntirePickupCallback',
        'requiresBothBaselinesForTheSameFreshReceiptAndCompleteLoad',
        'disabledOrDuplicateTerminalCallbackCannotSilentlyCompletePickup',
        'rejectsAnotherReceiptResourceOrIncompleteBindingBeforeDispatch',
        'rejectsAChangedStationCoverageSlotOrRescheduledRequest',
        'propagatesPickupInitializationFailure',
        'rejectsLateResourceReplacement',
        'rejectsLateLossOfFreshBookingAuthority',
        'dispatchCannotKeepTheBookingProofOrUseItForAnotherSnapshot',
        'dispatchChecksStayOnTheIssuingThreadAndPhysicalResource',
    ],
    BASE + 'workflow.internal.PickupDispatchContextTests': [
        'afterHoursDispatchRetainsTheExactCoverageDecision',
        'targetIdentityUsesOnlyTheOriginalOpsContextAndResource',
        'coverageRequiresCurrentBookingAndTheExactOwnerDecision',
        'changedRouteDuringProjectionCannotAuthorizeNewWork',
        'missingRouteChangedQuoteAndWrongRequestNeverEnterMerchantScope',
        'merchantCannotSwitchResourceSlotRevisionOrServiceOrOutliveRevocation',
    ],
    BASE + 'workflow.internal.PickupReceivingWorkflowTests': [
        'confirmationPinsOpsAndResolvesStationFromTheNetworkOnlyUnderChange',
        'scanRejectsForeignResourcesWrongPurposeRevisionSiteAndLostLocks',
        'staleStationOrLateSessionRevocationCannotAuthorizeTracking',
        'recoveryOnlyUsesTheClerksOriginalKeyWithoutNewWriteAuthority',
        'readOperationsDoNotIssueConfirmationOrSurviveTheCallback',
    ],
    BASE + 'workflow.internal.PickupSlotSelectionTests': [
        'continuousCalendarIncludesAnOngoingWindowUntilLocalMidnightOnly',
        'newSalesCloseAtStartWhileExistingPickupCanStillRun',
        'pricingUsesTheLockedServerSlotAndRequiresVacancy',
        'lockedOfferBindsFullStationSetAndSlotRevision',
        'lockedOfferDeniesTruncatedChangedOrAmbiguousPages',
        'lockedOfferRechecksPublicationTimeAndAccessAfterPagination',
        'rejectsSlotZoneDifferentFromTheStationZone',
        'choosesOnlyStationCoveringTheWholeSlot',
        'refusesAmbiguousDuplicateOrIncompleteStationSets',
        'requiresExactAreaServiceDatasetAndPublishedRoute',
        'deniesMissingFutureOrExpiringCoverageAndInactiveOffer',
        'staleSlotOrChangedTimezoneCannotReuseTheDecision',
        'recheckRequiresExactCoverageAndStationVersionsFromOrders',
        'senderChangesRequireVerifiedAbsenceForThisRequestRevision',
        'secondRescheduleRequiresFreshHistoryForLatestSnapshotOfSameRequest',
        'senderChangesAdvanceTheLockedVersionAndRetainTheExactMultiParcelBooking',
        'senderChangesNeverWrapOrReuseAnExhaustedRequestRevision',
        'deniedSenderAccessStopsBothActionsInsideDispatchRead',
        'assignmentOrLostSourceBlocksBothSenderActionsOnRecheck',
        'rescheduleRechecksStationServiceCoverageAndTimeWithoutEditingTheBooking',
        'reschedulingCannotRewriteOrDowngradeTheOriginalSlotRevision',
    ],
    BASE + 'workflow.internal.web.CourierPickupHttpTests': [
        'handoversUseOriginalCourierAndOnlyExposeVerifiedStationReceipt',
        'handoverRejectsPartialReceiptMixedStationAndNonProgressingPage',
        'listUsesCurrentCourierWithoutAddressOrShipmentAndRechecksLateRollback',
        'listRejectsForgedScopeDuplicateParametersAndInvalidCursors',
        'missingSourceCannotMasqueradeAsEmptyOrIssueAnInvalidPage',
        'detailUsesLiveNativeIdentityAndOnlyReturnsApprovedFieldsAfterCommit',
        'detailRejectsBodyQueryAndInvalidLocatorAfterSessionAdmission',
        'foreignMissingAndRevokedTasksCannotDiscloseAnAddress',
        'rollbackAfterProjectionCannotReturnPrivateDetail',
        'nativeScanRecoveryReturnsOnlyCommittedBindingAndNeverSubmits',
        'collectionAndFailureReturnOnlyTheirOwnOutcome',
        'commandInputsRejectForgedFieldsDuplicatesAndMissingPreconditions',
        'unreadableRequestDoesNotEnterDispatchOrReportADeliveryOutage',
        'unknownDeniedStaleAndUnavailableAreNeverAutomaticRetries',
        'wrongReceiptAndLateRollbackNeverReportSuccess',
    ],
    BASE + 'workflow.internal.web.PickupAssignmentHttpTests': [
        'assignAndRecoverUseIdenticalSelectionAndOnlySubmitRecordsAction',
        'reassignmentLookupChecksTheSameBodyWithoutWritingOrReturningTheReason',
        'rejectsMissingAmbiguousOrUnadmittedReassignmentsBeforeDispatch',
        'admissionPrecedesInputAndLateRollbackSuppressesReceipt',
        'rejectsExtraFieldsAndMalformedVersionsBeforeDispatch',
        'lookupCannotSupplyBodyExtraFlagsOrAmbiguousIdentifiers',
        'conflictScopeAndUnverifiedSourceRemainDistinct',
        'bothPickupAudiencesCanStartWithoutSharingEligibilityOrPublishingStationCommands',
    ],
    BASE + 'workflow.internal.web.PickupPoolHttpTests': [
        'recommendationIsOptInAndMustBeOnTheCompleteEligiblePage',
        'recoveryUsesCurrentStationAndOriginalConsentAndNeverActsOnRead',
        'recoveryRejectsForgedAuthorityWrongScopeAndRevocation',
        'candidatesBindTheExactRequestAndOnlyExposeIdAndDisplayName',
        'replacementDirectoryRequiresBothPartsOfThePredecessor',
        'directoryRejectsUnknownOrAmbiguousSelectionAndAdmissionChanges',
        'directoryRejectsWrongRequestDuplicateOrSelfAndInvalidContinuation',
        'scopedReadUsesExactCursorAndLocalDateWithoutDisclosingBooking',
        'closedQueryRejectsAmbiguityBeforeReadingAnyCandidate',
        'invalidSessionAndLostScopeDenyEvenAnEmptyPage',
        'rollbackOrWrongStationCannotPublishResults',
    ],
    BASE + 'workflow.internal.web.PickupReceivingHttpTests': [
        'scanAndConfirmUseExactVersionsAndOriginalKeyWhileRecoveryOnlyReads',
        'malformedOrForgedScansNeverReachWorkflow',
        'confirmationRequiresOneKeyAndANonemptyDistinctSet',
        'listingIsBoundedAndReadsRejectBodiesAndQueryAuthority',
        'admissionPrecedesParsingAndUnknownSourcesAreNeverEmptyOrSuccessful',
        'mvcRoutesReturnNoStoreAndUseTheSharedProblemEnvelope',
        'selectionConflictsReturnSafeReasonsWithoutRecordingActivity',
    ],
    BASE + 'workflow.internal.web.PickupShippingTests': [
        'roadServicePreservesPickupAndExplicitCodWithoutAddingBookingFields',
        'exactSlotChoiceDistinguishesPickupFromLegacyDropOff',
        'invalidOrCallerPricedSelectionsCannotFallBackToDropOff',
        'quoteResponsesHideRoutingProofAndFailuresDoNotExposeInternalData',
    ],
}
for _suite, _methods in PICKUP_COMPOSITION_REQUIRED.items():
    REQUIRED.setdefault(_suite, []).extend(_methods)

# Reviewed persistent TEST roster cases; retain all existing required suites.
REQUIRED[BASE + 'identity.internal.infrastructure.FileCashierRosterTests'] = [
    'installedSourceIsBoundToTheExactDatabaseRuntimeAndDigest',
    'unknownFieldsDuplicateKeysAndMissingCoverageAreNotAccepted',
]


# Persistent TEST Cashier grants must use the actual Dispatch runtime composition.
REQUIRED[BASE + 'dispatch.internal.infrastructure.WorkforceCashierRuntimeTests'] = [
    'defaultAndUnrelatedFlagsDoNotEnableFinanceGrants',
    'acceptedTestCompositionEnablesOnlyApprovedRemittanceAndCashierPermissions',
    'exceptionCatalogIsOptInAndPreservesCurrentFinancePermissions',
    'missingOrUnsafeIsolationIsRejected',
]


# Reviewed CUS-07 source composition; keep every inherited required case.
CUS07_RUNTIME_COMPOSITION_REQUIRED = {
    "com.elogistic.backend.dispatch.internal.CourierHandbackConfigurationTests": [
        "defaultOffAndExcludedProfilesRegisterNoNativeProvider",
        "onlyOneCompleteOrdersProviderMaySupplyNativeConfirmationAndRecovery"
    ],
    "com.elogistic.backend.dispatch.api.DeliveryReattemptLinkTests": [
        "designationUsesTheEffectiveSiteAndRechecksBothIssuersBeforeReturning",
        "designationRejectsStaleAttemptHistoryHolderAssignmentAndAcceptedPod",
        "designationAfterRetryRequiresTheIndependentOriginalOpsReceiptAndNoLiveSibling",
        "originalReleaseIsCheckedOnlyForTheSameApprovedHistoryAndSecondFailure",
        "secondAssignmentUsesOriginalMovementOnlyForTheExactUnfinishedParcel",
        "receiptMustMatchTheEntireArchivedLoadAndBothConfirmations",
        "changedHolderMovementOrVersionInvalidatesOnlyCurrentUse",
        "approvalMustBeFreshAndCannotReuseTheOriginalAssignmentOrChangeSite",
        "previouslyApprovedFailureDoesNotSurviveNewDecisionHistoryOrAttempt"
    ],
    "com.elogistic.backend.dispatch.internal.DeliveryFailureConfigurationTests": [
        "defaultOffAndExcludedProfilesExposeNoFailureOrReattemptAdapters",
        "reportingDoesNotEnableDispatcherMutation",
        "explicitReattemptUsesExistingStoreWithoutDatabaseProvisioning"
    ],
    "com.elogistic.backend.dispatch.internal.StationHandbackConfigurationTests": [
        "noDefaultBeanAndNoFallbackWhenOrdersIsMissing",
        "bothTestBindingsAndLiveSandboxAreRequired",
        "returnReceiptBindingRequiresExplicitLiveTestPolicy"
    ],
    "com.elogistic.backend.dispatch.internal.application.CourierHandbackTests": [
        "expiredSuccessorReadsOriginalFailureAndConfirmsEffectiveAssignmentOnlyOnce",
        "expiredSuccessorRejectsUnverifiedFailureLostAccessAndNonIssuerBeforeWrite",
        "missingOrMismatchedUndeliveredProofStopsBeforePossessionAndAppend",
        "secondFailureUsesTheCurrentViewAndApprovalButRecoveryNeverRechecksPossession",
        "onlyDesignatedFailureReachesStationAndStillRequiresStationScans",
        "originalKeyReadsAfterCustodyChangeButNeverWithChangedHistoryActorOrKey",
        "lockedHistoryRequiresRecordedStateAndNeverCreatesAConfirmation",
        "lockedHistoryReconcilesTheExactDatabaseInstantAndAllItemsAfterMovement",
        "originalLookupAfterStationReceiptUsesCourierKeyAndExpires",
        "originalLookupCannotSkipProofOrChangeTransactionOperationOrDesignation",
        "missingConfirmationWrongStationAndUnverifiedModeStopBeforeOrders",
        "originalLookupRechecksConfirmationModeAndGrantsAfterOrders",
        "otherAuthorizedStationOrRevisionCannotSubstituteForTheDesignatedStation",
        "confirmationHeaderAndImmutableHistoryMustBothMatchBeforeReadback",
        "readbackRequiresTheOriginalServerMicrosecondAndIdentity",
        "unconfirmedUnknownKeyOrMissingReceiptCannotBeginANewConfirmation",
        "changedDesignationOrMissingIndependentContactEvidenceBlocksConfirmation",
        "neverConfirmCodDeliveredForeignOrIncompletePossession",
        "acceptedPodOrWrongCompletionCannotHideBehindTerminalNone",
        "revokedScopeBetweenPhysicalReadAndAppendStopsTheCommand",
        "changedAuthorityAfterAppendMustAbortTheTransaction",
        "corruptConfirmationIdOnReadbackCannotReachStation",
        "bothFailuresNeedIndependentEvidenceAndTwoStationScansForOneConfirmation",
        "losingOneFailureAtPhysicalLockBlocksTheWholeSetBeforeAppend",
        "revokingOnlyOneFailureAfterAppendMustPreventReturningAConfirmation",
        "secondAttemptRequiresOriginalReleaseButNotPossessionOfDeliveredSibling"
    ],
    "com.elogistic.backend.dispatch.internal.application.StationHandbackReviewTests": [
        "registeredScanUsesLockedTimeAndReplaysWithoutASecondHolderRead",
        "scanReplayRejectsChangedPayloadTargetOrKeyAndRequiresCurrentRights",
        "unavailableScanKeyAndMissingHistoryNeverStartAnotherSubmission",
        "secondKeyForTheSameParcelCannotBypassPreviouslyLockedScans",
        "registrationRejectsChangedCustodyLabelAndLateDenialBeforeAppend",
        "changedScanReadBackAndLateRevocationAbortTheRegistration",
        "scanPreflightChecksOnlyTheDesignatedMemberInsideTheLiveOrdersView",
        "scanPreflightDeniesChangedCustodyAndRechecksAccessAfterLabelComparison",
        "stationScanAuthorityIsRequiredEvenWithAnIssuedDesignation",
        "invalidOrReplacedDigestFailsBeforeAnyReceiptAndNeverLeaksFromScan",
        "stationRecordsOnlyTheDesignatedSubsetAndReplaysWithoutReadingNewHolders",
        "unknownKeyAndMissingArchivedReceiptNeverBecomeNewConfirmations",
        "anExactLoadCannotSubstituteForTheClerksOriginalScanSelection",
        "changedHolderOrMissingCourierOrNonCodProofStopsBeforeStationWrite",
        "lostRightsAndExpiredViewsCannotSubmitEvenWithMatchingScans",
        "scanIdsUsePostgresUuidOrderingBeforeLockingAndComparing",
        "recordedTwoParcelSelectionRecoversInEitherOrderWithoutCurrentCustody",
        "newReceiptCannotClaimATimeLaterThanItsPostgresTransaction",
        "receiptReadBackMustPreserveLockedScanTimeAndFollowObservation",
        "recoversOnlyTheOriginalHandbackWithoutRequiringLiveCourierPossession",
        "historicalConfirmationStillRequiresCurrentRightsAndTheExactStation",
        "changedCommandOrScanSelectionNeverRecoversAnotherReceipt",
        "archivedStationAndCourierMustAgreeOnHistoryAttemptAndNonCod",
        "missingOrDeniedDesignationNeverReadsCourierOrPhysicalFacts",
        "currentStationAndRequestRevisionsMustMatchBeforeLockingCourier",
        "matchingAttemptCannotReplaceTheHistoryConfirmedByTheCourier",
        "lossOfOrdersViewOrAdmissionAfterPhysicalReadInvalidatesTheComparison",
        "scansMustFallBetweenCourierConfirmationAndLockedObservation",
        "readOnlyAndStaleStationCannotEvenLockTheReturnRequest",
        "matchingFailureAndAssignmentNeverReplaceTheDesignationOrCourierConfirmation",
        "evenAConsistentReplacementPairCannotAdoptTheOriginalSelection",
        "losingTheDesignationDuringHolderReadInvalidatesAnOtherwiseExactSet",
        "onlyConfirmedNonCodFailureForTheDesignatedParcelCanReachTheStation",
        "missingReplacedAndMismatchedEvidenceStopsBeforePhysicalRead",
        "unavailableOrExplicitNoFailureNeverAllowsReceivingEvenWithAnOldProof",
        "aPriorApprovalOrFailureAfterTheCourierConfirmationCannotStartAHandback",
        "secondFailureRequiresTheRealLinkAndOriginalTwoSidedRelease",
        "detectsViewLossAndRevocationAcrossThePhysicalCallback"
    ],
    "com.elogistic.backend.dispatch.internal.domain.DeliveryFailureSiteScopeTests": [
        "successfulDeliveryOrReadAloneCannotAdmitAFailure",
        "receiptAccessAndReplayRequireCurrentCourierAtTheExactStation",
        "commitCheckRejectsExpiryRevocationReissueOrChangedAssignment"
    ],
    "com.elogistic.backend.dispatch.internal.domain.DeliveryReattemptPolicyTests": [
        "onlyTheFirstAbsenceOrRescheduleWithinTheServerWindowCanRetry",
        "refusalOrSecondFailureOnlyPermitsRequestingHandback",
        "aDifferentSiteHolderOrProposedCourierCannotAuthorizeReassignment",
        "staleAssignmentMissingCustodyOrCrossShipmentNeverMatches",
        "deliveredUnassignedBlockedCodOrUnknownSourcesCannotRetry",
        "missingEvidenceOrImpossibleChronologyDoesNotInventAFailure"
    ],
    "com.elogistic.backend.dispatch.internal.domain.StationHandbackTests": [
        "aPendingParcelIsNeverAnExactReceiptEvenWhenItWouldCompleteTheLoad",
        "onlyTheDesignatedFailedParcelCanComeBackFromAMixedLoad",
        "deniesStaleAttemptChangedRequestAndWrongParticipants",
        "requiresExplicitActiveAssignmentAndVerifiedTerminalAbsence",
        "rejectsAnotherHolderOrLaterReleaseToTheSameCourier",
        "rejectsScansFromAnotherConfirmationClerkOrStationAndMissingOrRepeatedScans",
        "checksEachFailedItemWithoutDependingOnScanOrder",
        "recoveryChecksOriginalKeyParticipantsAndConfirmationWithoutRequiringCurrentPossession",
        "aReceiptCannotDoubleAsItsOwnCustodyMovement",
        "historicalMovementMustBeNewAndIncrementEachReleasedVersionOnce",
        "equalParcelAndScanSetsCannotHideSwappedBindingsOrDuplicatedRows"
    ],
    "com.elogistic.backend.dispatch.internal.infrastructure.CourierHandbackTransactionTests": [
        "recoveryCannotReadTheIssuingTransactionsProvisionalConfirmation",
        "aNewTransactionOnTheSameThreadDoesNotInheritAWrite"
    ],
    "com.elogistic.backend.dispatch.internal.infrastructure.DeliveryReattemptsTests": [
        "onlyFirstFailureAndExactHistoryAreAccepted",
        "requiresLocalTestBothGatesAndAnExistingTransaction",
        "invalidKeyOrSiteCannotReachApprovalOrReceipt",
        "rejectsChangedReleaseFactsBeforeConsultingTheCourierOrReadingTheDatabase",
        "onlyVerifiedApprovalRevisionCanSelectTheSecondFailure",
        "selectionRequiresNativeCallerAndActiveLocalTestFlags",
        "failurePermissionRejectsNonNativeTransactionsEvenWithTheGateEnabled",
        "deniedNativeContextMarksThePhysicalTransactionRollbackOnly"
    ],
    "com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbacksTests": [
        "expiredReleaseUsesOnlyTwelveOriginalFieldsAndRejectsAnotherAssignmentOrStation",
        "cursorNeverDisclosesAHiddenCandidateOrLosesTheNextVisibleOne",
        "confirmedTailDoesNotExposeACursorOrPretendThereIsAnotherPage",
        "sourceAbsenceOrFaultCannotBeAnEmptyInbox",
        "denyRepeatedProjectionAndNonAdvancingCursor",
        "rejectSubstitutedRequestOrStation",
        "partialReorderedWrongParcelAndStaleAssignmentNeverMatchTheServerDesignation"
    ],
    "com.elogistic.backend.orders.internal.FailedDeliveryConfigurationTests": [
        "defaultOffAndExcludedProfilesRegisterNoSource",
        "explicitTestCompositionUsesOneOwningReaderWriterAndRejectsOtherEnvironments"
    ],
    "com.elogistic.backend.orders.internal.PreIntakeCancellationConfigurationTests": [
        "defaultAndExcludedProfilesDoNotRegisterTheWriter",
        "explicitTestProfileRequiresEveryPolicyAndUsesOneProviderForHttpAndIntake"
    ],
    "com.elogistic.backend.orders.internal.domain.FailedDeliveryPolicyTests": [
        "expiredSuccessorRetainsOneFailureAndDistinctHistoryWithoutChangingHolder",
        "successorWriteUsesFirstFailureEvenAfterEarlyApproval",
        "firstTwoFailuresPermitReviewOnlyAndThirdPrecludesAnotherAttempt",
        "policyLimitIsNotAProductConstant",
        "refusalNeverNeedsThreeFailuresAndAnAddressRequiresVerification",
        "anOpenReleaseCanHavePreviousAttemptsButNeverProvesFailure",
        "missingSourceOrDecisionIsNeverASubstituteForVerifiedAbsence",
        "neverReadSiblingRestrictionsOrAcceptAnotherShipmentOrHold",
        "staleRevisionOrExistingDispositionCannotOpenAnotherReview",
        "inconsistentCountOrPolicyHistoryIsBlockedEvenForReturnReview",
        "reviewUsesTheLifetimeCountAcrossDifferentAssignmentsAndReleaseMovements",
        "exactPositiveReferencesAndReleasedCustodyAreRequired",
        "contactAndSiteIndependentlyEstablishTheSourceOfAbsence",
        "unansweredContactClosedDoorAndSiteExceptionsNeverStandInForAbsence",
        "reschedulingAndRefusalRequireTheirOwnRecipientConfirmation",
        "missingContactAndLegacyBooleanCannotAuthorizeANewCohort",
        "acceptedPodBlocksFailureEvenBeforeDeliveredIsCommitted",
        "secondAttemptRequiresLiveCompletionOfTheExactCurrentAssignmentAndParcel",
        "newCohortRetryClosesExactlyAtTwentyFourHoursAfterTheFirstFailure",
        "refusalAndSecondFailureOnlyAllowAHandbackRequest",
        "newPolicyRejectsOldHistoryStaleAttemptsAndBlockedOrMissingRestrictions",
        "handbackRequiresAnIndependentCurrentRequestAndStationVersion",
        "handbackRetainsOnlyTheDesignatedSubsetAndRejectsMixedBindings",
        "handbackRejectsReplacedAttemptsHistoryMovementOrAssignment",
        "handbackNeverUpgradesLegacyPolicyOrReusesAReattemptApproval",
        "automaticDesignationAtExactCutoffBindsOnlyTheCurrentAssignmentStation",
        "refusesUnavailableStationRestrictionStaleHistoryAndLateRevocation",
        "secondAttemptKeepsMovementAndMixedStationVersionsCannotFormOneHandback"
    ],
    "com.elogistic.backend.orders.internal.infrastructure.HandbackRequestViewTests": [
        "onlyExactDesignatedLabelOrRecordedDigestMatches",
        "readAccessMissingEvidenceAndStaleRequestNeverPermitScan",
        "checksThreadTransactionLifetimeAndRevocation"
    ],
    "com.elogistic.backend.merchant.internal.infrastructure.ReturnRecipientMandateTests": [
        "currentExactMandateHasNoRoleFallbackAndViewExpires",
        "currentAuthorizationRemainsRequiredAtCommit",
        "disabledProviderFailsBeforeLookup",
        "wrongAuthenticatedAccountCannotSelectAnotherRecipient",
        "callerCannotSubstituteTransactionOrEscapeWithAuthority",
        "currentMandateChangeBeforeCommitFailsClosed",
        "nonTestAndUnapprovedDecisionAreRejected"
    ],
    "com.elogistic.backend.dispatch.internal.infrastructure.ReturnHandoverBoundaryTests": [
        "defaultOffRejectsBeforeSqlAndMarksRollback",
        "currentSourceAndAuthorizationRemainRequiredThroughCommit",
        "missingCoverageCannotReachThePhysicalWriter",
        "historicalReceiptLookupNeverRequiresFreshEligibilityOrWrites",
        "wrongResponseResourceFailsClosed",
        "operationsCannotSubstituteForRecipientConfirmation",
        "exactSetUsesPostgresUuidOrderAndRejectsImplicitAcknowledgement",
        "forwardPlanningKeepsTheExistingPayloadWithoutReturnMetadata",
        "reversePlanningBindsOnlyTheApprovedExactSetInCanonicalOrder",
        "reversePlanningRejectsIncompleteDuplicateAndWrongShipmentProofs",
        "returnPlanningMetadataIsTestOnlyAndAbsentFromOrdinaryReads"
    ],
    "com.elogistic.backend.orders.internal.infrastructure.ReturnHandoverViewTests": [
        "routingUsesOnlyTheDecidedSetAndTheOriginalBookingWithoutSenderData",
        "routingRejectsUnverifiedUseAndLateHoldRevocationOrChangedSource",
        "requiresVerifiedOwnerOrExactOrganizationAndFacility",
        "rejectsWrongOriginRecipientAndAnyMismatchInAuthorizedSet",
        "staleSourceHoldRevocationAndEscapedViewsFailClosed",
        "outboundAreasAndServiceStayBoundToTheApprovedSelection",
        "originalVersionOnlyOnTheIssuedThreadAndResource",
        "missingOrIncompatibleSourcesNeverSelectADefaultService"
    ],
    "com.elogistic.backend.workflow.internal.CourierFailureCommandsTests": [
        "bookingRequiresExplicitNonCodAndAnAuthorizedRelease",
        "bookingScopeExpiresAndCannotSwitchParcelThreadOrTransaction",
        "bookingClassificationMustStillHoldAfterTheAppend",
        "receiptOnlyAdmissionNeverStartsBookingOrAllowsOtherEnvironments",
        "receiptRequiresFreshAccessEveryTimeEvenWhenOrdersReturnsEarly",
        "revocationBetweenLookupAndReceiptSuppressesBothRecoveryAndReplay",
        "courierReportingUsesOnlyRecordedLineageAndCannotSupplyADispatcherCommand",
        "recordedLinkIsCheckedBeforeAndAfterAppendWithoutTheDispatcherCommand",
        "recordedPathCannotAdmitFirstFailureMissingApprovalOrStaleDecision",
        "recordedReplayNeedsReceiptAuthorityButNeverResolvesAnotherLink",
        "exactSecondAttemptIsCheckedOnBothSidesOfTheAppend",
        "firstAttemptCannotClaimAnEarlierApproval",
        "missingOrSubstitutedHistoryFailsBeforeIssuingALink",
        "wrongResourceKeyActorOrReleaseAndWriteDuringRecoveryAreDenied"
    ],
    "com.elogistic.backend.workflow.internal.CourierFailureConfigurationTests": [
        "defaultContextRegistersNeitherReportingNorHttp",
        "excludedProfilesCannotRegisterFailureHttpEvenWithTestSettings",
        "enabledLocalAndTestUseOneOrdersProviderAndOneController",
        "rejectsOtherEnvironmentsAndAnUnrelatedRootReader",
        "bookingAdapterRequiresAnExplicitNonCodResultAndRetainsOwningCallbacks"
    ],
    "com.elogistic.backend.workflow.internal.CourierFailureReportingTests": [
        "missingConfirmationOrInvalidVersionNeverReachesTheProvider",
        "revocationAfterTheOrdersReadBlocksSubmissionAndExpiresItsProof",
        "aDifferentMovementOrCustodyVersionCannotAuthorizeEvenRecovery",
        "firstFailureUsesTheExactReleaseAndExpiresItsSourceProof",
        "recoveryNeverConfirmsEvenWhenTheReceiptIsUnknown",
        "secondFailureUsesTheRecordedApprovalForBothOperations",
        "substitutedCourierAssignmentOrShipmentCannotReachOrders",
        "missingProofChangedTransactionOrWrongRevisionNeverAdmitsAnAttempt"
    ],
    "com.elogistic.backend.workflow.internal.CourierHandbackRequestsTests": [
        "expiredApprovalUsesOnlyOriginalFailureAndTheLockedSuccessor",
        "expiredApprovalRejectsSubstitutionsAndMissingOrRepeatedChecks",
        "eachMemberRequiresLiveBookingAndTheSameStationOnFirstWriteAndReplay",
        "mixedDecisionVersionsDuplicateOrSkippedMembersAndSubstitutedReceiptsFailClosed",
        "otherActorInvalidPredecessorAndMixedShipmentCannotOpenOrders",
        "stationChangeOrLostAuthorityOnSecondParcelAbortsTheEntireRequest",
        "codOrAnUnverifiedReleaseCannotBecomeARequest"
    ],
    "com.elogistic.backend.workflow.internal.CurrentReturnEvidenceTests": [
        "preservesParcelDesignationsAcrossUnsignedDatabaseAndJavaOrdering",
        "rejectsMissingDuplicateForeignOrMisboundProofBeforeWork",
        "lostOrChangedStationProofInvalidatesTheResult",
        "reversePlanningUsesTheSameBookedServiceAndExactCommittedHandbacks",
        "reversePlanningRejectsMissingProofOrAnotherBookedSelectionBeforeWork",
        "reversePlanningRechecksSourceAfterConsumerAndRejectsForeignTransactions",
        "reversePlanningAccessCannotEscapeOrSwitchThreadParcelOrTransaction",
        "reverseRoutingRequiresSeparatePublicationAndKeepsOriginalBookingFacts",
        "reverseRoutingDeniesWrongPublicationFrozenPointAndParcelBeforeWrite"
    ],
    "com.elogistic.backend.workflow.internal.DispatcherFirstFailureTests": [
        "firstAttemptUsesOnlyResolvedEvidenceAndClosesTheCallback",
        "recordedDecisionCannotIssueNewApproval",
        "duplicateSubmissionResolvesOnlyTheRecordedDecision",
        "missingDispatchKeyCannotReadOrdersOrStartAWrite",
        "recoveryMissNeverFallsBackToSubmit",
        "changedAssignmentDeniedBeforeConsultingOrders",
        "missingOriginalCheckOrChangedMovementVersionCannotSubmit",
        "transferToAnotherCourierOrShipmentCannotAuthorizeRecovery",
        "wrongScopeOrModeCannotAuthorizeLookup"
    ],
    "com.elogistic.backend.workflow.internal.DispatcherReattemptCommandsTests": [
        "authorizesOnlyOneExactDecisionAndExpiresBothProofs",
        "recoveryAndKnownKeyNeverIssueAnOrdersDecision",
        "rejectsChangedStationKeyReleaseOperationResourceOrThread",
        "missingOrdersVerificationExpiresProofsAndAborts",
        "revokedIdentityAfterVerificationCannotPublishReceipt",
        "missingReceiptCheckWrongKeyAndFreshWriteOnRecoveryAreDenied",
        "unissuedContextAndProductionCannotStartWork"
    ],
    "com.elogistic.backend.workflow.internal.web.CourierFailureHttpTests": [
        "onlyTheAttemptAndServerTimeLeaveTheCommittedCommand",
        "recoveryAlwaysUsesTheSameObservationAndCannotFallBackToSubmission",
        "rejectsClientHistoryMalformedNoteAndAmbiguousOrMissingEvidence",
        "bothRoutesRejectDuplicateHeadersQueryAndMissingPreconditions",
        "invalidSessionAndAmbientTransactionNeverReachEitherCommand",
        "commitFailureSuppressesBothProvisionalResults"
    ],
    "com.elogistic.backend.workflow.internal.web.CourierHandbackHttpTests": [
        "defaultOffAndMixedProfilesDoNotRegisterHandbackRoutes",
        "mvcSerializesExactMobileSelectionAndReceiptWithNoStore",
        "oneParcelCannotBelongToTwoPendingRequestsOnTheSamePage",
        "listingIsPrivateAndDoesNotExtendTheSession",
        "noForeignOrRepeatedSelectionCanEscape",
        "commandAndReceiptUseTheExactSelectionButOnlyCommandIsMeaningful",
        "unusedKeyDoesNotReportRevocationOrConfirmAgain",
        "unknownRevokedOrRolledBackRecoveryCannotFallBackToAWrite",
        "denyMalformedOrAmbiguousOriginalBeforeThePort",
        "rejectsConfigurationDriftAfterStartupBeforeAnySourceAccess",
        "stopsIfCourierEnvironmentChangesDuringConfirmation",
        "rechecksHandbackSwitchAtCommit",
        "requiresWritableAdmissionTransactionEvenWhenLookingUpReceipt",
        "refusesNonTestEnvironmentsAndProvisionalTransactions"
    ],
    "com.elogistic.backend.workflow.internal.web.DispatcherReattemptHttpTests": [
        "webRoutesKeepTheOriginalKeyAndSeparateReceiptFromWrite",
        "submitReturnsOnlyCommittedProjection",
        "receiptNeverFallsBackToSubmission",
        "closedInputRejectsAuthorityHintsAndDuplicateHeaders",
        "noResponseFromNestedOrFailedCommit",
        "revokedStaleAndConflictAreDistinct"
    ],
    "com.elogistic.backend.workflow.internal.web.StationHandbackHttpTests": [
        "selectionRequiresPairedCanonicalCursorAndNoOtherInput",
        "selectionBindsCurrentOpsAndExpiresAccessOnReturn",
        "detailWireExposesOnlyClerkProjectionAndNeverCaches",
        "lateRevocationAndMissingEvidenceNeverReturnSuccessfulEmptyPage",
        "scanRecoveryRequiresExactLocatorAndReturnsOnlyCommittedId",
        "confirmationRequiresConsentAndRecoversOnlyTheOriginalMinimalReceipt"
    ]
}
for _suite, _methods in CUS07_RUNTIME_COMPOSITION_REQUIRED.items():
    REQUIRED.setdefault(_suite, []).extend(_methods)

# Approved group E Customer Return request/history composition.
CUSTOMER_RETURN_INGRESS_REQUIRED = {
    "com.elogistic.backend.workflow.internal.web.CustomerReturnHttpTests": [
        "requestUsesExistingWorkflowAndOnlyDisclosesApprovedReceiptMetadata",
        "previewUsesOwningSourcesWithoutAKeyAndOnlyReturnsTheVerifiedParcelSet",
        "receiptMissDoesNotCreateOrApproveAReturn",
        "historyRestoresOnlyTheSubmittedReceiptWithoutOriginalKeyOrMutation",
        "duplicateUnknownAndAuthorityFieldsAreRejectedBeforeProviderUse",
        "tlsOriginSizeAndLiveFlagRemainRequired",
        "businessContextIsAnExactPairAndNeverSuppliesActorAuthority",
        "sourceErrorsAndWrongOwnershipDoNotLeakPrivateMessages",
        "twoPartyReturnHttpOnlyReturnsBoundMetadataAndUsesSeparateSessions",
        "physicalReturnHttpReceiptMissNeverWritesAndConflictsAreRedacted",
        "physicalReturnHttpRejectsExtraAuthorityMalformedBodiesAndTransport",
        "physicalReturnHttpDefaultOffAndScopesFailClosed"
    ],
    "com.elogistic.backend.workflow.internal.CustomerReturnWorkflowTests": [
        "historyUsesCurrentPersonalOwnerAndNeverWritesOrRecordsActivity",
        "previewRequiresCurrentScopeAndCannotCreateARequestOrRecordActivity",
        "businessRequestUsesIdentityScopeAndRecordsActivityOnlyOnFreshWrite",
        "partialScopeWrongFacilityAndMissingPermissionCannotReadOrCreate",
        "revokedDuringRecoveryDeniesEvenAnExistingReceipt",
        "personalReceiptNeverBorrowsMerchantAuthorityOrCreatesOnMiss",
        "recipientConfirmationUsesCurrentCustomerAndRecoversBeforeWriting",
        "stationCompletionUsesIndependentOpsAndOriginalConfirmationBinding",
        "physicalReceiptLookupNeverWritesOnMissAndRevocationStillDenies",
        "physicalReturnBindingIsDefaultOffAndCannotReplaceOwningApproval"
    ],
    "com.elogistic.backend.orders.internal.FailedDeliveryConfigurationTests": [
        "returnFlagCannotInventAnOriginalDropOffSource"
    ]
}
for _suite, _methods in CUSTOMER_RETURN_INGRESS_REQUIRED.items():
    REQUIRED.setdefault(_suite, []).extend(_methods)

# Single-Parcel Handback request ingress reuses existing Orders/Dispatch commands.
HANDBACK_REQUEST_INGRESS_REQUIRED = {
    BASE + 'workflow.internal.CourierHandbackDesignationTests': [
        'freshRequestUsesOnlyServerResolvedExpectedAndExistingAssignmentNetworkChecks',
        'unresolvedLookupNeverCreatesOrResolvesNewCommandInput',
        'existingOriginalReturnsWithoutRepeatingDesignation',
        'bookingProofAndCurrentHandbackAuthorityRemainMandatoryOnReceiptLookup',
        'changedServerReleaseOrTransactionCannotIssueARequest'
    ],
    BASE + 'workflow.internal.web.CourierHandbackRequestHttpTests': [
        'responseUsesExistingSelectionDisclosureAfterCommitAndRecordsOnlyFreshActivity',
        'unresolvedRecoveryCannotCreateOrRecordActivity',
        'ambiguousPayloadHeadersQueryAndNonHttpsNeverReachWorkflow',
        'changedScopeCommitFailureOrMutationOnRecoveryCannotDiscloseAReceipt',
        'ambientTransactionCannotReturnAProvisionalResult'
    ]
}
for _suite, _methods in HANDBACK_REQUEST_INGRESS_REQUIRED.items():
    REQUIRED.setdefault(_suite, []).extend(_methods)

RETURN_ELIGIBILITY_PG_REQUIRED = ['freshBusinessReturnSerializesWithClaimAndRequesterRevocation', 'freshBusinessReturnStartsFromCanonicalReleaseAndSeparateFailedAttempts']
REQUIRED[IDENTITY_GRANTS] += RETURN_ELIGIBILITY_PG_REQUIRED

# Isolated Return source, independent review and reverse preparation stay mandatory.
REQUIRED[BASE + 'orders.internal.ReturnSourceConfigurationTests'] = [
    'owningCoverageAndIsolatedEnvironmentRemainRequired',
    'fileMustMatchPinnedDigestAndExactCheckpointSchema',
    'personalReviewRequiresIndependentClearanceAndExactParcelPair',
    'configurationIsDefaultOffAndNeverCreatesFallbackCoverage',
]
REQUIRED[BASE + 'workflow.internal.web.StationReturnApprovalHttpTests'] = [
    'currentSupportsReloadAndReceiptMissNeverApproves',
    'approvalUsesOnlyCurrentSessionAndCanonicalCaseCommand',
    'rejectsUntrustedTransportPayloadAndMissingAcknowledgementBeforeWorkflow',
    'switchRevocationAndInternalErrorsFailClosedWithFiniteDisclosure',
]
REQUIRED[BASE + 'workflow.internal.web.StationReturnPlanningHttpTests'] = [
    'workspaceProjectsOnlySelectedRouteParcelAndPlanningMetadata',
    'commandAndReceiptBindOriginalContentButNeverDiscloseTheCommandKey',
    'rejectsExtraFactsInvalidTransportMissingAcknowledgementAndUnapprovedOperations',
    'manifestAndTripCommandsUseTheOriginalVersionAndRecoveryNeverDispatchesAWrite',
    'defaultOffAndSourceErrorsDoNotBecomePermissionOrStateFallbacks',

]

REQUIRED[BASE + 'pricing.internal.PublicComparisonTests'] = [
    'publishedCardsSurviveAStandardRevisionAndDoNotReuseItsPrices',
    'appliesEachCardPerParcelWithoutIssuingQuotes',
    'provincialCardsUseEachParcelsOwnStepsInTestOnly',
    'failsClosedOutsideOptedInPilotOrWhenTariffChanges',
]
REQUIRED[BASE + 'workflow.internal.web.RoadBookingTests'] = [
    'measurementsRequireExactScanAndPreserveTheWeightBracket',
    'cutoffUsesTheLocalAcceptanceTimeAndNeverBookingTime',
]
REQUIRED[IDENTITY_GRANTS].insert(
    REQUIRED[IDENTITY_GRANTS].index('networkPersistentExceptionsPreserveFinanceAndAuthorization'),
    'roadServiceBookingIsolated',
)
REQUIRED[IDENTITY_GRANTS].insert(
    REQUIRED[IDENTITY_GRANTS].index('roadServiceBookingIsolated'),
    'unifiedCodPreservesTestBaseline',
)

# Goal 4.2B. Keep the two-Courier case in the disposable PostgreSQL lane.
REQUIRED[BASE + 'dispatch.internal.infrastructure.JdbcCourierHandbacksTests'] += [
    'handbackReceiptAcceptsExactlyOnePositiveProofAcrossVersions',
]
REQUIRED[BASE + 'finance.internal.infrastructure.ReconciliationJournalTests'] += [
    'shortageCannotReopenEarlyPeriodAfterCorrection',
    'excessCannotReopenEarlyPeriodAfterCorrection',
]
REQUIRED[BASE + 'finance.internal.infrastructure.UnifiedCorrectionDutiesTests'] = [
    'bothAssignmentsRequireTheSameCaseStationAndOriginalCashierKey',
    'checksCommittedHoldAndOriginalPartiesAndRemovesAccessBeforeCommit',
]
REQUIRED[BASE + 'identity.internal.infrastructure.HandbackTerminalHistoryTests'] = [
    'handbackRequiresBothOriginalHistoriesWithNoTerminalOutcome',
]
REQUIRED[IDENTITY_GRANTS].insert(
    REQUIRED[IDENTITY_GRANTS].index('networkPersistentExceptionsPreserveFinanceAndAuthorization'),
    'pickupAssignmentRevocationIsolated',
)
REQUIRED[BASE + 'identity.internal.web.CorrectionBrowserAdmissionTests'] = [
    'onlyExplicitCorrectionRoutesBindAndStayBoundToTheSameOperation',
]
REQUIRED[BASE + 'orders.internal.infrastructure.BusinessManagementFiltersTests'] += [
    'pickupAndJourneyDoNotExtendExportGrammar',
]
REQUIRED[BASE + 'workflow.internal.CourierFailureReportingTests'] += [
    'wholeCodLoadRequiresOneReleaseAndRecoversBothOriginalAttempts',
    'otherRequiresNoteAndOnlyRescheduleAcceptsProposedTime',
]
REQUIRED[BASE + 'workflow.internal.CourierHandbackDesignationTests'] += [
    'codAnchorRequiresEveryHeldParcelOnCreationAndReceiptWithoutAnotherDecision',
    'anotherReleaseMovementCannotJoinTheHandbackEvenUnderTheSameCourier',
]
REQUIRED[BASE + 'workflow.internal.ShipmentJourneyTests'] += [
    'loadsDistinguishReleasedHeldCompletedAndRevokedWithoutCountingSuccessorTwice',
    'failureHintsRespectCodAssignmentExpiryAndRights',
]
REQUIRED[BASE + 'workflow.internal.web.CourierFailureHttpTests'] += [
    'onlyTheOriginalPayloadCanRecoverAnObservationWithNote',
]
REQUIRED[BASE + 'workflow.internal.web.CustomerJourneyFilterTests'] = [
    'partialDeliveryNeedsEveryParcelAndOnlyCurrentMovementsCount',
    'approvedReturnIsNeitherTransitNorReceiptBySender',
    'cancellationRequiresTheWholeShipment',
    'invalidQueryOrUnavailableSourcesNeverFallBackToUnfilteredResults',
]
REQUIRED[BASE + 'workflow.internal.web.PickupAssignmentHttpTests'] += [
    'revocationRequiresItsOriginalProofAndKeepsTheReasonPrivate',
]

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', required=True)
    parser.add_argument('--output', required=True)
    parser.add_argument('--mode', choices=['architecture', 'h2', 'postgres', 'foundation'], required=True)
    parser.add_argument('--maven-exit', type=int, required=True)
    args = parser.parse_args()
    raise SystemExit(0 if verify(args.source, args.output, args.mode, args.maven_exit) else 1)
