export {
  QaScenarioId,
  QaScenarioOption,
  QA_SYNTHETIC_ACCOUNT_PREFIX,
  QA_SCENARIO_OPTIONS,
  isQaSyntheticAccountId,
  getQaScenarioOptions,
  isQaEnabledForEnvironment,
  getQaSyntheticCatalogDetails,
  catalogDetailToDiscoverItem,
  publishedWorkToDiscoverItem,
  detailToCatalogSummary,
  buildQaDiscoverItems,
  buildQaCatalogItems,
  buildQaCatalogDetail,
  buildQaFilterOptions,
  buildQaInterestOptions
} from './src/main/ets/fixtures/QaScenarios';

export {
  QA_USER_SHEN_ID,
  QA_USER_GU_ID,
  QA_USER_LIN_ID,
  QA_USER_ZHOU_ID,
  buildQaDemoAccountSessions
} from './src/main/ets/backend/QaSimulatedDataset';

export {
  QaWireRequest,
  QaWireResponse,
  QaSimulatedBackend
} from './src/main/ets/backend/QaSimulatedBackend';
