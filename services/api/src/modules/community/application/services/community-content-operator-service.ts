import {
  markForAiOperator,
  moderateArticleCommandSchema,
  operatorArticlesQuerySchema,
  operatorWorksQuerySchema,
  operatorFeaturedQuerySchema,
  operatorUsersQuerySchema,
  recommendUserCommandSchema,
  moderateWorkCommandSchema,
  featuredMutationSchema,
  featuredSettingsMutationSchema,
  operatorDeleteBodySchema,
  operatorReadScopeFor,
  operatorRemoveThreadSchema,
} from "@moya/contracts/internal/community-operator";
import {
  CommunityInputError,
  CommunityNotFoundError,
} from "../errors/community-request-errors.js";
import type { CommunityContentOperatorPort } from "../ports/community-content-operator-port.js";
import type { DiscussionPort } from "../ports/discussion-port.js";
const parse = <T>(
  schema: {
    safeParse: (
      input: unknown,
    ) => { success: true; data: T } | { success: false };
  },
  input: unknown,
): T => {
  const result = schema.safeParse(input);
  if (!result.success)
    throw new CommunityInputError("Invalid operator command");
  return result.data;
};
/** The internal command contract is enforced here, outside the Public API transport. */
export class CommunityContentOperatorService {
  constructor(
    private readonly content: CommunityContentOperatorPort | undefined,
    private readonly discussion: DiscussionPort | undefined,
    private readonly operator = "owner",
  ) {}
  private contentPort() {
    if (!this.content) throw new CommunityNotFoundError();
    return this.content;
  }
  readWorks(input: unknown) {
    return this.contentPort().readWorks(
      parse(operatorWorksQuerySchema, input),
      ...operatorReadScopeFor(this.operator),
    );
  }
  readFeatured(input: unknown) {
    return this.contentPort().readFeatured(
      parse(operatorFeaturedQuerySchema, input),
      ...operatorReadScopeFor(this.operator),
    );
  }
  moderateWork(id: string, input: unknown) {
    return this.contentPort().moderateWork(
      id,
      this.operator,
      parse(moderateWorkCommandSchema, input),
    );
  }
  readArticles(input: unknown) {
    return this.contentPort().readArticles(
      parse(operatorArticlesQuerySchema, input),
    );
  }
  readArticle(id: string) {
    return this.contentPort().readArticle(id);
  }
  moderateArticle(id: string, input: unknown) {
    return this.contentPort().moderateArticle(
      id,
      this.operator,
      parse(moderateArticleCommandSchema, input),
    );
  }
  readUsers(input: unknown) {
    return this.contentPort().readUsers(
      parse(operatorUsersQuerySchema, input),
      ...operatorReadScopeFor(this.operator),
    );
  }
  recommendUser(input: unknown) {
    return this.contentPort().recommendUser(
      this.operator,
      parse(recommendUserCommandSchema, input),
    );
  }
  setFeatured(input: unknown) {
    return this.contentPort().setFeatured(
      this.operator,
      parse(featuredMutationSchema, input),
    );
  }
  setFeaturedQuantity(input: unknown) {
    return this.contentPort().setFeaturedQuantity(
      this.operator,
      parse(featuredSettingsMutationSchema, input),
    );
  }
  async deleteBody(id: string, input: unknown) {
    if (!this.discussion) throw new CommunityNotFoundError();
    const command = parse(operatorDeleteBodySchema, input);
    const outcome = await this.discussion.operatorDeleteBody(
      this.operator,
      id,
      command.requestId,
      command.reason,
    );
    const answer = { deleted: true };
    return outcome === "deleted"
      ? answer
      : markForAiOperator(
          this.operator,
          answer,
          outcome === "replayed" ? "replayed" : "alreadyInPlace",
        );
  }
  removeThread(id: string, input: unknown) {
    if (!this.discussion) throw new CommunityNotFoundError();
    const command = parse(operatorRemoveThreadSchema, input);
    return this.discussion.removeDiscussionThread(
      this.operator,
      id,
      command.requestId,
      command.expectedAffectedCount,
      command.reason,
    );
  }
}
