"use client";
import type { DiscoverInterestOptions } from "@moya/contracts";
import { InterestChoices } from "../settings/discover-recommendations";
export const DiscoverInterestCard = ({
  options,
}: {
  options: DiscoverInterestOptions["options"];
}) => (
  <section className="discover-interest-card" aria-label="兴趣方向">
    <h3>想多看些什么？</h3>
    <p>选几个感兴趣的方向，发现页会多安排这类内容，可在设置里修改或关闭。</p>
    <InterestChoices options={options} initial={{}} card />
    <a href="/policies/privacy">隐私政策</a>
  </section>
);
