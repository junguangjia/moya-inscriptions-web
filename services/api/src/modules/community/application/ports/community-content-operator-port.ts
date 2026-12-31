import type {
  ModerateArticleCommand,
  ModerateArticleResult,
  OperatorArticleDetail,
  OperatorArticlePage,
  OperatorArticlesQuery,
  OperatorReadScope,
  OperatorWorksQuery,
  OperatorFeaturedQuery,
  OperatorUsersQuery,
  OperatorUserPage,
  RecommendUserCommand,
  OperatorWork,
  OperatorWorkPage,
  ModerateWorkCommand,
  FeaturedMutation,
  FeaturedSettingsMutation,
  FeaturedPage,
} from "@moya/contracts/internal/community-operator";
export interface CommunityContentOperatorPort {
  readWorkTitle(id: string): Promise<string | null>;
  readWorks(
    query: OperatorWorksQuery,
    scope?: OperatorReadScope,
  ): Promise<OperatorWorkPage>;
  readUsers(
    query: OperatorUsersQuery,
    scope?: OperatorReadScope,
  ): Promise<OperatorUserPage>;
  recommendUser(
    operator: string,
    input: RecommendUserCommand,
  ): Promise<{ version: number }>;
  moderateWork(
    id: string,
    operator: string,
    input: ModerateWorkCommand,
  ): Promise<OperatorWork>;
  /** admin-mcp-full-control-v1: members' submitted Articles. */
  readArticles(query: OperatorArticlesQuery): Promise<OperatorArticlePage>;
  readArticle(id: string): Promise<OperatorArticleDetail>;
  moderateArticle(
    id: string,
    operator: string,
    input: ModerateArticleCommand,
  ): Promise<ModerateArticleResult>;
  readFeatured(
    query: OperatorFeaturedQuery,
    scope?: OperatorReadScope,
  ): Promise<FeaturedPage>;
  setFeatured(
    operator: string,
    input: FeaturedMutation,
  ): Promise<{ version: number }>;
  setFeaturedQuantity(
    operator: string,
    input: FeaturedSettingsMutation,
  ): Promise<{ version: number }>;
}
