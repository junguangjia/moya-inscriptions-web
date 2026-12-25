"use client";

import { useEffect, useRef, useState } from "react";
import { usePathname, useSearchParams } from "next/navigation";
import {
  Link,
  Logout,
  useAuth,
  useNav,
  usePreferences,
  useTheme,
} from "@payloadcms/ui";
import { NewConnectionNotice } from "../agent-connections/new-connection-notice";
import { AdminIcon } from "../branding/Brand";
import { excludeOwnerAnalyticsDevice } from "../analytics/device";
import { UiIcon } from "./Icon";
import { currentWorkspace, workspacePages, workspaces } from "./routes";

export const WorkspaceNavigation = ({
  developmentAgentsEnabled = false,
  agentConnectionsEnabled = false,
}: {
  readonly developmentAgentsEnabled?: boolean;
  readonly agentConnectionsEnabled?: boolean;
}) => {
  const { user } = useAuth();
  const { hydrated, navOpen, navRef, shouldAnimate, setNavOpen } = useNav();
  const { theme, setTheme } = useTheme();
  const { getPreference } = usePreferences();
  const pathname = usePathname();
  const params = useSearchParams();
  const active = currentWorkspace(pathname, params);
  const [navigationReady, setNavigationReady] = useState(false);
  useEffect(() => {
    if (!hydrated) return;
    if (!window.matchMedia("(min-width: 1025px)").matches) {
      setNavOpen(false);
      setNavigationReady(true);
      return;
    }
    let current = true;
    // Wait for Payload's initial preference read; it otherwise races this default.
    const finish = () => {
      if (!current) return;
      setNavOpen(window.matchMedia("(min-width: 1025px)").matches);
      setNavigationReady(true);
    };
    const fallback = window.setTimeout(finish, 750);
    let afterPreference: number | undefined;
    void getPreference("nav")
      .catch(() => undefined)
      .then(() => {
        window.clearTimeout(fallback);
        // Payload applies the preference through another async layer. Finish
        // the desktop default after that microtask chain, including old false.
        afterPreference = window.setTimeout(finish, 0);
      });
    return () => {
      current = false;
      window.clearTimeout(fallback);
      window.clearTimeout(afterPreference);
    };
  }, [hydrated, getPreference, setNavOpen]);
  useEffect(() => {
    if (user?.collection !== "users" || user.role !== "owner") return;
    const controller = new AbortController();
    void excludeOwnerAnalyticsDevice(controller.signal);
    return () => controller.abort();
  }, [user?.collection, user?.role]);
  // A reviewer gets the same navigation without the Owner-only pages (Issue #441).
  const reviewer = user?.collection === "users" && user.role === "reviewer";
  if (user?.collection !== "users" || (user.role !== "owner" && !reviewer))
    return null;
  const closeOnMobile = () => {
    if (window.matchMedia("(max-width: 1024px)").matches) setNavOpen(false);
  };
  return (
    <aside
      className={[
        "nav",
        "archive-nav",
        navOpen && "nav--nav-open",
        hydrated && "nav--nav-hydrated",
        shouldAnimate && "nav--nav-animate",
      ]
        .filter(Boolean)
        .join(" ")}
      inert={!hydrated || !navOpen || undefined}
      data-archive-nav-pending={!navigationReady || undefined}
      aria-label="管理后台导航"
    >
      <div className="nav__scroll" ref={navRef}>
        <Link
          className="archive-nav__brand"
          href="/admin"
          prefetch={false}
          onClick={closeOnMobile}
          aria-label="由于艺管理后台工作台"
        >
          <AdminIcon />
          <span>
            由于艺<span className="archive-nav__caption">管理后台</span>
          </span>
        </Link>
        <nav className="nav__wrap archive-nav__links" aria-label="工作区">
          {workspaces.map((workspace) => (
            <Link
              key={workspace.id}
              href={
                (
                  workspacePages(
                    workspace,
                    developmentAgentsEnabled,
                    agentConnectionsEnabled,
                    reviewer,
                  )[0] ?? workspace.pages[0]
                ).href
              }
              prefetch={false}
              onClick={closeOnMobile}
              className="archive-nav__link"
              data-workspace={workspace.id}
              aria-current={
                active?.workspace.id === workspace.id ? "page" : undefined
              }
            >
              <UiIcon name={workspace.icon} size="sm" />
              <span>{workspace.label}</span>
              {active?.workspace.id === workspace.id ? (
                <span aria-hidden="true" className="archive-nav__mark" />
              ) : null}
            </Link>
          ))}
        </nav>
        <div className="archive-nav__footer">
          <Link
            href="/admin/account"
            prefetch={false}
            className="archive-nav__account"
            onClick={closeOnMobile}
          >
            <UiIcon name="user" size="sm" />
            <span>个人账号</span>
          </Link>
          <div className="archive-nav__controls">
            <button
              type="button"
              className="archive-icon-button"
              aria-label={theme === "dark" ? "切换浅色界面" : "切换深色界面"}
              title={theme === "dark" ? "切换浅色界面" : "切换深色界面"}
              onClick={() => setTheme(theme === "dark" ? "light" : "dark")}
            >
              <UiIcon
                name={theme === "dark" ? "theme-light" : "theme-dark"}
                size="sm"
              />
            </button>
            <Logout />
          </div>
        </div>
      </div>
    </aside>
  );
};

/** Flat sibling navigation also covers Payload collection create/edit/version views. */
export const WorkspaceTabs = ({
  developmentAgentsEnabled = false,
  agentConnectionsEnabled = false,
}: {
  readonly developmentAgentsEnabled?: boolean;
  readonly agentConnectionsEnabled?: boolean;
}) => {
  const { user } = useAuth();
  const { navOpen } = useNav();
  const pathname = usePathname();
  const params = useSearchParams();
  const current = currentWorkspace(pathname, params);
  const activeLink = useRef<HTMLAnchorElement | null>(null);
  useEffect(() => {
    activeLink.current?.scrollIntoView({ block: "nearest", inline: "nearest" });
  }, [pathname, params]);
  const reviewer = user?.collection === "users" && user.role === "reviewer";
  if (user?.collection !== "users" || (user.role !== "owner" && !reviewer))
    return null;
  // Here because this is the one slot on every page, the dashboard included,
  // and the importMap needs no entry for it. AI connections are the Owner's.
  const notice =
    agentConnectionsEnabled && !reviewer ? <NewConnectionNotice /> : null;
  if (!current || current.workspace.id === "home") return notice;
  const pages = workspacePages(
    current.workspace,
    developmentAgentsEnabled,
    agentConnectionsEnabled,
    reviewer,
  );
  return (
    <>
      {notice}
      <div
        className="archive-workspace-bar"
        data-current-workspace={current.workspace.id}
        data-nav-open={navOpen}
      >
        <span className="archive-workspace-name">
          <UiIcon name={current.workspace.icon} size="sm" />
          {current.workspace.label}
        </span>
        <nav
          className="archive-workspace-tabs"
          aria-label={`${current.workspace.label}页面`}
        >
          {pages.map((page) =>
            pathname === "/admin/community-moderation/content" &&
            page.href.split("?")[0] === pathname ? (
              <a
                href={page.href}
                key={page.href}
                className="archive-workspace-tab"
                title={"description" in page ? page.description : undefined}
                aria-description={
                  "description" in page ? page.description : undefined
                }
                aria-current={
                  current.page.href === page.href ? "page" : undefined
                }
                ref={current.page.href === page.href ? activeLink : undefined}
                onClick={(event) => {
                  if (
                    event.button !== 0 ||
                    event.metaKey ||
                    event.ctrlKey ||
                    event.shiftKey ||
                    event.altKey
                  )
                    return;
                  event.preventDefault();
                  window.history.pushState(null, "", page.href);
                }}
              >
                {page.label}
              </a>
            ) : (
              <Link
                href={page.href}
                key={page.href}
                prefetch={false}
                className="archive-workspace-tab"
                title={"description" in page ? page.description : undefined}
                aria-description={
                  "description" in page ? page.description : undefined
                }
                aria-current={
                  current.page.href === page.href ? "page" : undefined
                }
                ref={current.page.href === page.href ? activeLink : undefined}
              >
                {page.label}
              </Link>
            ),
          )}
        </nav>
      </div>
    </>
  );
};
