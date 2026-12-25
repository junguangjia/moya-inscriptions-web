export type BreakpointName = 'xs' | 'sm' | 'md' | 'lg' | 'xl';
export type WidthClass = 'compact' | 'medium' | 'wide';
export type LayoutMode = 'single-column' | 'split-pane';
export type ViewportOrientation = 'portrait' | 'landscape' | 'square';

export const XS_MAX_EXCLUSIVE_VP = 320;
export const COMPACT_MAX_EXCLUSIVE_VP = 600;
export const WIDE_MIN_INCLUSIVE_VP = 840;
export const XL_MIN_INCLUSIVE_VP = 1440;

export const BOOTSTRAP_STATE_STORAGE_KEY = 'artvenn_bootstrap_shell_state_v2';

export interface ShellMetrics {
  widthVp: number;
  heightVp: number;
  breakpoint: BreakpointName;
  widthClass: WidthClass;
  layoutMode: LayoutMode;
  orientation: ViewportOrientation;
  masterPaneWidthVp: number;
  contentPaddingVp: number;
}

export interface DiagnosticProbe {
  readonly id: string;
  readonly code: string;
  readonly title: string;
  readonly subtitle: string;
  readonly summary: string;
  readonly checklist: string[];
}

export const BOOTSTRAP_PROBES: DiagnosticProbe[] = [
  {
    id: 'viewport',
    code: '01',
    title: '官方五档断点与布局切换',
    subtitle: 'WidthBreakpoint (xs/sm/md/lg/xl) · <600 / 600–839 / >=840 vp',
    summary: '严格按实时可用容器宽度（vp）对齐 HarmonyOS 官方五档断点，不使用设备型号分支，也不做固定物理像素假设。',
    checklist: [
      'xs/sm (<600vp · compact)：单栏垂直流布局（手机竖屏 / 折叠屏外屏 / 窄分屏）',
      'md (600–839vp · medium)：紧凑双栏分栏布局（折叠屏展开 / 中等窗口）',
      'lg/xl (>=840vp · wide)：宽双栏分栏布局（平板横竖屏 / 宽自由窗口）'
    ]
  },
  {
    id: 'continuity',
    code: '02',
    title: '几何变化与状态连续性',
    subtitle: 'State V2 (@ObservedV2 / AppStorageV2) · Rotation & Fold Continuity',
    summary: '基于 ArkUI 状态管理 V2（@ComponentV2 + AppStorageV2），在旋转、分屏或折叠/展开切换时保持计数与选中项连续不丢失。',
    checklist: [
      '点击计数按钮并切换诊断项后，执行旋转、分屏或折叠/展开',
      '确认状态计数器与当前选中诊断项保持原值不变',
      '确认几何变更计数与系统 WidthBreakpoint 实时同步刷新'
    ]
  },
  {
    id: 'architecture',
    code: '03',
    title: '单应用多端底座边界',
    subtitle: 'ArkTS · ArkUI V2 · Stage Model · Single Entry HAP',
    summary: '当前工程为 Issue #166 官方多端引导底座：单一应用身份、单一 entry HAP 覆盖 Phone 与 Tablet，折叠屏为自适应形态。',
    checklist: [
      '纯原生 ArkTS + ArkUI V2 + Stage，无 WebView / 跨端套壳',
      '支持全屏 / 分屏 / 悬浮窗、受控旋转与横屏挖孔避让（avoid_cutout）',
      '下一步任务：harmony-native-catalog-read-v1（Navigation + Repeat + RCP）'
    ]
  },
  {
    id: 'runtime',
    code: '04',
    title: '性能与发布安全基线',
    subtitle: 'Profiler Baseline · Signing Hygiene · Isolated Scope',
    summary: '配合 DevEco Profiler / AppAnalyzer 记录冷启、掉帧、CPU 与内存基线，并保持本地签名与设备隐私零入库。',
    checklist: [
      '首帧仅渲染轻量原生组件，无同步磁盘/网络阻塞',
      '亮色与深色模式随系统自动切换，四边安全区与挖孔自动避让',
      '所有本地调试签名（.sign/）、华为账号与设备标识均不提交进 Git'
    ]
  }
];

export function sanitizeDimensionVp(value: number): number {
  if (!Number.isFinite(value) || value < 0) {
    return 0;
  }
  return Math.round(value * 10) / 10;
}

export function classifyBreakpoint(widthVp: number): BreakpointName {
  const safeWidth = sanitizeDimensionVp(widthVp);
  if (safeWidth >= XL_MIN_INCLUSIVE_VP) {
    return 'xl';
  }
  if (safeWidth >= WIDE_MIN_INCLUSIVE_VP) {
    return 'lg';
  }
  if (safeWidth >= COMPACT_MAX_EXCLUSIVE_VP) {
    return 'md';
  }
  if (safeWidth >= XS_MAX_EXCLUSIVE_VP) {
    return 'sm';
  }
  return 'xs';
}

export function mapSystemWidthBreakpoint(rawEnumValue: number): BreakpointName {
  switch (rawEnumValue) {
    case 0:
      return 'xs';
    case 1:
      return 'sm';
    case 2:
      return 'md';
    case 3:
      return 'lg';
    case 4:
      return 'xl';
    default:
      return 'sm';
  }
}

export function classifyWidthClass(widthVp: number): WidthClass {
  const bp = classifyBreakpoint(widthVp);
  if (bp === 'lg' || bp === 'xl') {
    return 'wide';
  }
  if (bp === 'md') {
    return 'medium';
  }
  return 'compact';
}

export function resolveLayoutMode(widthClass: WidthClass): LayoutMode {
  return widthClass === 'compact' ? 'single-column' : 'split-pane';
}

export function classifyOrientation(widthVp: number, heightVp: number): ViewportOrientation {
  const safeWidth = sanitizeDimensionVp(widthVp);
  const safeHeight = sanitizeDimensionVp(heightVp);
  if (safeWidth === 0 || safeHeight === 0 || Math.abs(safeWidth - safeHeight) < 24) {
    return 'square';
  }
  return safeWidth > safeHeight ? 'landscape' : 'portrait';
}

export function computeShellMetrics(widthVp: number, heightVp: number): ShellMetrics {
  const safeWidth = sanitizeDimensionVp(widthVp);
  const safeHeight = sanitizeDimensionVp(heightVp);
  const breakpoint = classifyBreakpoint(safeWidth);
  const widthClass = classifyWidthClass(safeWidth);
  const layoutMode = resolveLayoutMode(widthClass);
  const orientation = classifyOrientation(safeWidth, safeHeight);

  let masterPaneWidthVp = 0;
  let contentPaddingVp = 16;
  if (widthClass === 'wide') {
    masterPaneWidthVp = Math.min(360, Math.max(280, Math.round(safeWidth * 0.34)));
    contentPaddingVp = 24;
  } else if (widthClass === 'medium') {
    masterPaneWidthVp = Math.min(300, Math.max(240, Math.round(safeWidth * 0.4)));
    contentPaddingVp = 20;
  }

  return {
    widthVp: safeWidth,
    heightVp: safeHeight,
    breakpoint,
    widthClass,
    layoutMode,
    orientation,
    masterPaneWidthVp,
    contentPaddingVp
  };
}

export function findProbeById(probeId: string): DiagnosticProbe {
  for (let i = 0; i < BOOTSTRAP_PROBES.length; i++) {
    if (BOOTSTRAP_PROBES[i].id === probeId) {
      return BOOTSTRAP_PROBES[i];
    }
  }
  return BOOTSTRAP_PROBES[0];
}
