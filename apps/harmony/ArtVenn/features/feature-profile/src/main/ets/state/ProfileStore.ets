import {
  AuthorPrivacySettings,
  AuthorProfile,
  AuthorRelationshipItem,
  DiscoverItem,
  PrivacyVisibility,
  PublishedWorkItem,
  generateRequestUuid,
  validateStudioNamePair
} from '@artvenn/core-model';
import { CommunityAuthProfileClient } from '@artvenn/core-network';

export type ProfileShelfTab = 'works' | 'favorites' | 'likes';
export type RelationshipSheetMode = 'none' | 'followers' | 'following' | 'blocks';

/**
 * Pure two-screen Profile state store (HM08):
 * - Loads public/own author profile, works, favorites, likes, followers,
 *   following, and own blocked accounts.
 * - Honors `privacy` visibility (`public` / `private`) honestly.
 * - Supports optimistic follow/unfollow, block/unblock, profile editing,
 *   and privacy mutations.
 */
@ObservedV2
export class ProfileStore {
  @Trace targetAuthorId: string = '';
  @Trace profile: AuthorProfile | undefined = undefined;
  @Trace loading: boolean = false;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  @Trace activeShelf: ProfileShelfTab = 'works';
  @Trace works: PublishedWorkItem[] = [];
  @Trace favorites: DiscoverItem[] = [];
  @Trace likes: DiscoverItem[] = [];
  @Trace shelfLoading: boolean = false;
  @Trace shelfNotice: string = '';

  // Relationship & Block sheets
  @Trace relationshipMode: RelationshipSheetMode = 'none';
  @Trace relationshipItems: AuthorRelationshipItem[] = [];
  @Trace relationshipLoading: boolean = false;

  // Profile Edit sheet
  @Trace editSheetOpen: boolean = false;
  @Trace editDisplayName: string = '';
  @Trace editBio: string = '';
  @Trace editStudioBase: string = '';
  @Trace editStudioSuffix: string = '';
  @Trace savingProfile: boolean = false;

  private readonly client: CommunityAuthProfileClient;

  constructor(client: CommunityAuthProfileClient) {
    this.client = client;
  }

  async openAuthor(authorId: string): Promise<void> {
    this.targetAuthorId = authorId;
    this.loading = true;
    this.errorMessage = '';
    this.statusMessage = '';
    const res = await this.client.readAuthor(authorId);
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.profile = undefined;
      this.errorMessage = res.errorMessage ?? '无法载入主页资料。';
      return;
    }
    this.profile = res.data;
    this.syncEditFieldsFromProfile(res.data);
    await this.loadShelf(this.activeShelf);
  }

  private syncEditFieldsFromProfile(p: AuthorProfile): void {
    this.editDisplayName = p.displayName;
    this.editBio = p.bio;
    const suffix = p.studioNameSuffix ?? '';
    const fullStudio = p.studioName ?? '';
    this.editStudioSuffix = suffix;
    this.editStudioBase = suffix.length > 0 && fullStudio.endsWith(suffix)
      ? fullStudio.slice(0, fullStudio.length - suffix.length)
      : fullStudio;
  }

  async selectShelf(tab: ProfileShelfTab): Promise<void> {
    this.activeShelf = tab;
    await this.loadShelf(tab);
  }

  async loadShelf(tab: ProfileShelfTab): Promise<void> {
    if (this.profile === undefined) {
      return;
    }
    const p = this.profile;
    this.shelfNotice = '';
    if (!p.isOwner && tab === 'favorites' && p.privacy.favorites === 'private') {
      this.favorites = [];
      this.shelfNotice = '对方已将收藏设为仅自己可见。';
      return;
    }
    if (!p.isOwner && tab === 'likes' && p.privacy.likes === 'private') {
      this.likes = [];
      this.shelfNotice = '对方已将喜欢设为仅自己可见。';
      return;
    }

    this.shelfLoading = true;
    if (tab === 'works') {
      const res = await this.client.readAuthorWorks(p.id, { page: 1, pageSize: 24 });
      this.shelfLoading = false;
      if (res.ok && res.data !== undefined) {
        this.works = res.data.items.slice();
      } else {
        this.shelfNotice = res.errorMessage ?? '无法载入作品列表。';
      }
    } else if (tab === 'favorites') {
      const res = await this.client.readAuthorFavorites(p.id, { page: 1, pageSize: 24 });
      this.shelfLoading = false;
      if (res.ok && res.data !== undefined) {
        this.favorites = res.data.items.slice();
      } else {
        this.shelfNotice = res.errorMessage ?? '无法载入收藏列表。';
      }
    } else {
      const res = await this.client.readAuthorLikes(p.id, { page: 1, pageSize: 24 });
      this.shelfLoading = false;
      if (res.ok && res.data !== undefined) {
        this.likes = res.data.items.slice();
      } else {
        this.shelfNotice = res.errorMessage ?? '无法载入喜欢列表。';
      }
    }
  }

  async openRelationshipList(mode: RelationshipSheetMode): Promise<void> {
    this.relationshipMode = mode;
    if (mode === 'none') {
      return;
    }
    this.relationshipLoading = true;
    this.relationshipItems = [];
    if (mode === 'blocks') {
      const res = await this.client.readOwnBlocks(1, 30);
      this.relationshipLoading = false;
      if (res.ok && res.data !== undefined) {
        this.relationshipItems = res.data.items.slice();
      }
      return;
    }
    if (this.profile === undefined) {
      this.relationshipLoading = false;
      return;
    }
    const res = mode === 'followers'
      ? await this.client.readFollowers(this.profile.id, 1, 30)
      : await this.client.readFollowing(this.profile.id, 1, 30);
    this.relationshipLoading = false;
    if (res.ok && res.data !== undefined) {
      this.relationshipItems = res.data.items.slice();
    }
  }

  async toggleFollow(): Promise<boolean> {
    if (this.profile === undefined || this.profile.isOwner) {
      return false;
    }
    const prev = this.profile;
    const nextFollowing = !prev.following;
    const nextFollowerCount = prev.totals.followers !== undefined
      ? Math.max(0, prev.totals.followers + (nextFollowing ? 1 : -1))
      : undefined;

    // Tap-immediate optimistic update
    this.profile = {
      id: prev.id,
      handle: prev.handle,
      displayName: prev.displayName,
      bio: prev.bio,
      studioName: prev.studioName,
      studioNameSuffix: prev.studioNameSuffix,
      ipLocation: prev.ipLocation,
      isOwner: prev.isOwner,
      following: nextFollowing,
      nextAvatarChangeAt: prev.nextAvatarChangeAt,
      avatar: prev.avatar,
      background: prev.background,
      privacy: prev.privacy,
      totals: {
        works: prev.totals.works,
        favorites: prev.totals.favorites,
        likes: prev.totals.likes,
        followers: nextFollowerCount,
        following: prev.totals.following
      }
    };

    const res = await this.client.setFollowing(prev.id, nextFollowing, generateRequestUuid());
    if (!res.ok) {
      // Honest rollback on failure
      this.profile = prev;
      this.errorMessage = res.errorMessage ?? '关注操作失败，已恢复原状态。';
      return false;
    }
    this.statusMessage = nextFollowing ? '已关注。' : '已取消关注。';
    return true;
  }

  async setBlockState(targetId: string, enabled: boolean): Promise<boolean> {
    const res = await this.client.setBlocking(targetId, enabled, generateRequestUuid());
    if (!res.ok) {
      this.errorMessage = res.errorMessage ?? '屏蔽设置失败，请重试。';
      return false;
    }
    if (!enabled && this.relationshipMode === 'blocks') {
      this.relationshipItems = this.relationshipItems.filter((item: AuthorRelationshipItem) => item.id !== targetId);
    }
    this.statusMessage = enabled ? '已屏蔽该账户。' : '已解除屏蔽。';
    return true;
  }

  async saveOwnProfileEdits(): Promise<boolean> {
    if (this.editDisplayName.trim().length === 0) {
      this.errorMessage = '昵称不能为空。';
      return false;
    }
    const base = this.editStudioBase.trim();
    const suffix = this.editStudioSuffix.trim();
    // Explicitly send empty strings (`""`) when both studio inputs are cleared so the
    // Backend clears an existing studio name instead of preserving it when omitted.
    let studioName: string = '';
    let studioSuffix: string = '';
    if (base.length > 0 || suffix.length > 0) {
      const combined = `${base}${suffix}`;
      const pairCheck = validateStudioNamePair(combined, suffix);
      if (!pairCheck.valid) {
        this.errorMessage = '斋号主体 1–5 字、后缀 1–2 字，总计不超过 7 字。';
        return false;
      }
      studioName = combined;
      studioSuffix = suffix;
    }

    this.savingProfile = true;
    this.errorMessage = '';
    const res = await this.client.updateOwnProfile({
      displayName: this.editDisplayName.trim(),
      bio: this.editBio.trim(),
      studioName,
      studioNameSuffix: studioSuffix,
      requestId: generateRequestUuid()
    });
    this.savingProfile = false;
    if (!res.ok || res.data !== true) {
      this.errorMessage = res.errorMessage ?? '资料保存失败，请重试。';
      return false;
    }
    this.editSheetOpen = false;
    this.statusMessage = '个人资料已保存。';
    if (this.profile !== undefined) {
      await this.openAuthor(this.profile.id);
    }
    return true;
  }

  async updatePrivacyField(
    field: 'favorites' | 'likes' | 'followers' | 'following',
    visibility: PrivacyVisibility
  ): Promise<boolean> {
    if (this.profile === undefined) {
      return false;
    }
    const prev = this.profile.privacy;
    const nextPrivacy: AuthorPrivacySettings = {
      favorites: field === 'favorites' ? visibility : prev.favorites,
      likes: field === 'likes' ? visibility : prev.likes,
      followers: field === 'followers' ? visibility : prev.followers,
      following: field === 'following' ? visibility : prev.following
    };
    const res = await this.client.updateOwnPrivacy(nextPrivacy, generateRequestUuid());
    if (!res.ok || res.data !== true) {
      this.errorMessage = res.errorMessage ?? '隐私设置保存失败，请重试。';
      return false;
    }
    const p = this.profile;
    this.profile = {
      id: p.id,
      handle: p.handle,
      displayName: p.displayName,
      bio: p.bio,
      studioName: p.studioName,
      studioNameSuffix: p.studioNameSuffix,
      ipLocation: p.ipLocation,
      isOwner: p.isOwner,
      following: p.following,
      nextAvatarChangeAt: p.nextAvatarChangeAt,
      avatar: p.avatar,
      background: p.background,
      privacy: nextPrivacy,
      totals: p.totals
    };
    this.statusMessage = '隐私设置已更新。';
    return true;
  }
}
