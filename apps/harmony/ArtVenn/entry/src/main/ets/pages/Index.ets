import {
  BOOTSTRAP_PROBES,
  DiagnosticProbe,
  ShellMetrics,
  computeShellMetrics,
  findProbeById,
  sanitizeDimensionVp
} from '../adaptive/LayoutMetrics';
import { BootstrapShellState, connectBootstrapShellState } from '../adaptive/BootstrapShellState';
import { HARMONY_TYPOGRAPHY } from '@artvenn/design-system';
import { OPENAPI_OPERATION_COUNT } from '@artvenn/core-model';

@Entry
@ComponentV2
struct Index {
  @Local private shellState: BootstrapShellState = connectBootstrapShellState();
  @Local private containerWidthVp: number = 0;
  @Local private containerHeightVp: number = 0;

  @Computed
  get activeMetrics(): ShellMetrics {
    const effectiveWidth = this.containerWidthVp > 0 ? this.containerWidthVp : this.shellState.windowWidthVp;
    const effectiveHeight = this.containerHeightVp > 0 ? this.containerHeightVp : this.shellState.windowHeightVp;
    return computeShellMetrics(effectiveWidth, effectiveHeight);
  }

  @Computed
  get selectedProbe(): DiagnosticProbe {
    return findProbeById(this.shellState.selectedProbeId);
  }

  private formatWidthClassLabel(metrics: ShellMetrics): string {
    if (metrics.widthClass === 'wide') {
      return `${metrics.breakpoint} · wide (>=840vp)`;
    }
    if (metrics.widthClass === 'medium') {
      return `${metrics.breakpoint} · medium (600–839vp)`;
    }
    return `${metrics.breakpoint} · compact (<600vp)`;
  }

  private formatLayoutModeLabel(metrics: ShellMetrics): string {
    return metrics.layoutMode === 'split-pane' ? '双栏自适应分栏' : '单栏紧凑视图';
  }

  @Builder
  BrandHeader() {
    Column({ space: 6 }) {
      Row({ space: 8 }) {
        Text('ARTVENN · 由于艺')
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .letterSpacing(1.2)
          .fontColor($r('app.color.accent_seal'))
        Text('BOOTSTRAP V2')
          .fontSize(11)
          .fontColor($r('app.color.ink_muted'))
          .padding({ left: 8, right: 8, top: 2, bottom: 2 })
          .borderRadius(999)
          .border({ width: 1, color: $r('app.color.border_hairline') })
      }
      .width('100%')

      Text('鸿蒙多端自适应诊断壳')
        .id('bootstrapTitle')
        .fontSize(this.activeMetrics.widthClass === 'compact' ? 22 : 24)
        .fontWeight(FontWeight.Bold)
        .fontColor($r('app.color.ink_primary'))

      Text(`单应用 · ArkUI V2 · Phone / Tablet / Foldable · ${OPENAPI_OPERATION_COUNT} API 契约已锁`)
        .fontSize(HARMONY_TYPOGRAPHY.captionFp + 1)
        .lineHeight(19)
        .fontColor($r('app.color.ink_muted'))
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
  }

  @Builder
  GeometryCard() {
    Column({ space: 12 }) {
      Row({ space: 8 }) {
        Text('实时容器几何 (vp)')
          .fontSize(14)
          .fontWeight(FontWeight.Medium)
          .fontColor($r('app.color.ink_primary'))
          .layoutWeight(1)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        Text(this.formatLayoutModeLabel(this.activeMetrics))
          .id('layoutModeBadge')
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor($r('app.color.accent_seal'))
          .padding({ left: 10, right: 10, top: 4, bottom: 4 })
          .borderRadius(999)
          .backgroundColor($r('app.color.accent_surface'))
          .flexShrink(0)
      }
      .width('100%')

      Row({ space: 10 }) {
        Column({ space: 4 }) {
          Text('容器可用尺寸 (vp)')
            .fontSize(11)
            .fontColor($r('app.color.ink_muted'))
          Text(`${this.activeMetrics.widthVp.toFixed(0)} × ${this.activeMetrics.heightVp.toFixed(0)} vp`)
            .id('containerSizeValue')
            .fontSize(14)
            .fontWeight(FontWeight.Medium)
            .fontColor($r('app.color.ink_primary'))
        }
        .alignItems(HorizontalAlign.Start)
        .padding(12)
        .borderRadius(12)
        .backgroundColor($r('app.color.paper_bg'))
        .border({ width: 1, color: $r('app.color.border_hairline') })
        .layoutWeight(1)
        .constraintSize({ minHeight: 68 })

        Column({ space: 4 }) {
          Text('官方宽度断点')
            .fontSize(11)
            .fontColor($r('app.color.ink_muted'))
          Text(this.formatWidthClassLabel(this.activeMetrics))
            .id('widthClassValue')
            .fontSize(14)
            .fontWeight(FontWeight.Medium)
            .fontColor($r('app.color.ink_primary'))
        }
        .alignItems(HorizontalAlign.Start)
        .padding(12)
        .borderRadius(12)
        .backgroundColor($r('app.color.paper_bg'))
        .border({ width: 1, color: $r('app.color.border_hairline') })
        .layoutWeight(1)
        .constraintSize({ minHeight: 68 })
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)

      Row({ space: 10 }) {
        Column({ space: 4 }) {
          Text('方向 / 折叠态只读')
            .fontSize(11)
            .fontColor($r('app.color.ink_muted'))
          Text(`${this.activeMetrics.orientation} · ${this.shellState.foldPosture}`)
            .id('postureValue')
            .fontSize(14)
            .fontWeight(FontWeight.Medium)
            .fontColor($r('app.color.ink_primary'))
        }
        .alignItems(HorizontalAlign.Start)
        .padding(12)
        .borderRadius(12)
        .backgroundColor($r('app.color.paper_bg'))
        .border({ width: 1, color: $r('app.color.border_hairline') })
        .layoutWeight(1)
        .constraintSize({ minHeight: 68 })

        Column({ space: 4 }) {
          Text('系统断点 / 几何变化')
            .fontSize(11)
            .fontColor($r('app.color.ink_muted'))
          Text(`${this.shellState.systemWidthBreakpoint} · ${this.shellState.geometryTransitions} 次`)
            .id('geometryTransitionsValue')
            .fontSize(14)
            .fontWeight(FontWeight.Medium)
            .fontColor($r('app.color.ink_primary'))
        }
        .alignItems(HorizontalAlign.Start)
        .padding(12)
        .borderRadius(12)
        .backgroundColor($r('app.color.paper_bg'))
        .border({ width: 1, color: $r('app.color.border_hairline') })
        .layoutWeight(1)
        .constraintSize({ minHeight: 68 })
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
    }
    .width('100%')
    .padding(16)
    .borderRadius(16)
    .backgroundColor($r('app.color.surface_card'))
    .border({ width: 1, color: $r('app.color.border_hairline') })
  }

  @Builder
  ContinuityCard() {
    Column({ space: 12 }) {
      Row() {
        Column({ space: 2 }) {
          Text('状态连续性探针')
            .fontSize(14)
            .fontWeight(FontWeight.Medium)
            .fontColor($r('app.color.ink_primary'))
          Text('旋转、分屏或折叠/展开后此计数与选中项应保持不变')
            .fontSize(12)
            .fontColor($r('app.color.ink_muted'))
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)

        Text(`${this.shellState.continuityCounter}`)
          .id('continuityCounterValue')
          .fontSize(28)
          .fontWeight(FontWeight.Bold)
          .fontColor($r('app.color.accent_seal'))
          .padding({ left: 12 })
      }
      .width('100%')

      Row({ space: 10 }) {
        Button('计数 +1')
          .id('incrementButton')
          .type(ButtonType.Capsule)
          .backgroundColor($r('app.color.accent_seal'))
          .fontColor($r('app.color.accent_on_seal'))
          .fontSize(14)
          .layoutWeight(1)
          .onClick(() => {
            this.shellState.adjustCounter(1, '计数器 +1');
          })

        Button('计数 -1')
          .id('decrementButton')
          .type(ButtonType.Capsule)
          .backgroundColor($r('app.color.paper_bg'))
          .fontColor($r('app.color.ink_primary'))
          .border({ width: 1, color: $r('app.color.border_hairline') })
          .fontSize(14)
          .layoutWeight(1)
          .onClick(() => {
            this.shellState.adjustCounter(-1, '计数器 -1');
          })

        Button('重置')
          .id('resetButton')
          .type(ButtonType.Capsule)
          .backgroundColor($r('app.color.paper_bg'))
          .fontColor($r('app.color.ink_muted'))
          .border({ width: 1, color: $r('app.color.border_hairline') })
          .fontSize(14)
          .onClick(() => {
            this.shellState.resetCounter();
          })
      }
      .width('100%')

      Text(`最近状态：${this.shellState.lastAction}`)
        .id('lastActionText')
        .fontSize(12)
        .fontColor($r('app.color.ink_muted'))
        .width('100%')
    }
    .width('100%')
    .padding(16)
    .borderRadius(16)
    .backgroundColor($r('app.color.surface_card'))
    .border({ width: 1, color: $r('app.color.border_hairline') })
  }

  @Builder
  ProbeList() {
    Column({ space: 8 }) {
      Text('引导验证项（切换后旋转或折叠以校验选中态保留）')
        .fontSize(12)
        .fontWeight(FontWeight.Medium)
        .fontColor($r('app.color.ink_muted'))
        .width('100%')

      ForEach(BOOTSTRAP_PROBES, (probe: DiagnosticProbe) => {
        Row({ space: 12 }) {
          Text(probe.code)
            .fontSize(12)
            .fontWeight(FontWeight.Bold)
            .fontColor(
              this.shellState.selectedProbeId === probe.id
                ? $r('app.color.accent_on_seal')
                : $r('app.color.accent_seal')
            )
            .width(28)
            .height(28)
            .textAlign(TextAlign.Center)
            .borderRadius(14)
            .backgroundColor(
              this.shellState.selectedProbeId === probe.id
                ? $r('app.color.accent_seal')
                : $r('app.color.accent_surface')
            )

          Column({ space: 2 }) {
            Text(probe.title)
              .fontSize(14)
              .fontWeight(this.shellState.selectedProbeId === probe.id ? FontWeight.Bold : FontWeight.Medium)
              .fontColor($r('app.color.ink_primary'))
            Text(probe.subtitle)
              .fontSize(11)
              .fontColor($r('app.color.ink_muted'))
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
          }
          .alignItems(HorizontalAlign.Start)
          .layoutWeight(1)
        }
        .id(`probeItem_${probe.id}`)
        .width('100%')
        .padding(12)
        .borderRadius(12)
        .backgroundColor(
          this.shellState.selectedProbeId === probe.id
            ? $r('app.color.surface_selected')
            : $r('app.color.surface_card')
        )
        .border({
          width: this.shellState.selectedProbeId === probe.id ? 1.5 : 1,
          color: this.shellState.selectedProbeId === probe.id
            ? $r('app.color.accent_seal')
            : $r('app.color.border_hairline')
        })
        .onClick(() => {
          this.shellState.selectProbe(probe);
        })
      }, (probe: DiagnosticProbe) => probe.id)
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
  }

  @Builder
  ProbeDetailCard() {
    Column({ space: 12 }) {
      Row({ space: 8 }) {
        Text(`诊断项 ${this.selectedProbe.code}`)
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor($r('app.color.accent_seal'))
          .padding({ left: 8, right: 8, top: 3, bottom: 3 })
          .borderRadius(999)
          .backgroundColor($r('app.color.accent_surface'))
        Text(this.selectedProbe.subtitle)
          .fontSize(11)
          .fontColor($r('app.color.ink_muted'))
          .layoutWeight(1)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      }
      .width('100%')

      Text(this.selectedProbe.title)
        .id('selectedProbeTitle')
        .fontSize(18)
        .fontWeight(FontWeight.Bold)
        .fontColor($r('app.color.ink_primary'))
        .width('100%')

      Text(this.selectedProbe.summary)
        .fontSize(14)
        .lineHeight(21)
        .fontColor($r('app.color.ink_primary'))
        .width('100%')

      Divider()
        .color($r('app.color.border_hairline'))

      Column({ space: 8 }) {
        ForEach(this.selectedProbe.checklist, (item: string) => {
          Row({ space: 8 }) {
            Text('•')
              .fontSize(14)
              .fontWeight(FontWeight.Bold)
              .fontColor($r('app.color.accent_seal'))
            Text(item)
              .fontSize(13)
              .lineHeight(20)
              .fontColor($r('app.color.ink_muted'))
              .layoutWeight(1)
          }
          .width('100%')
          .alignItems(VerticalAlign.Top)
        }, (item: string, index: number) => `${this.shellState.selectedProbeId}_${index}_${item}`)
      }
      .width('100%')
    }
    .width('100%')
    .padding(18)
    .borderRadius(16)
    .backgroundColor($r('app.color.surface_card'))
    .border({ width: 1, color: $r('app.color.border_hairline') })
    .alignItems(HorizontalAlign.Start)
  }

  @Builder
  CompactShell() {
    Scroll() {
      Column({ space: 14 }) {
        this.BrandHeader()
        this.GeometryCard()
        this.ContinuityCard()
        this.ProbeList()
        this.ProbeDetailCard()
      }
      .width('100%')
      .padding({
        left: this.activeMetrics.contentPaddingVp,
        right: this.activeMetrics.contentPaddingVp,
        top: 16,
        bottom: 24
      })
    }
    .width('100%')
    .height('100%')
    .scrollBar(BarState.Auto)
  }

  @Builder
  SplitShell() {
    Row() {
      Scroll() {
        Column({ space: 16 }) {
          this.BrandHeader()
          this.ProbeList()
        }
        .width('100%')
        .padding({
          left: this.activeMetrics.contentPaddingVp,
          right: 16,
          top: 20,
          bottom: 24
        })
      }
      .width(this.activeMetrics.masterPaneWidthVp)
      .height('100%')
      .scrollBar(BarState.Auto)

      Divider()
        .vertical(true)
        .color($r('app.color.border_hairline'))
        .height('100%')

      Scroll() {
        Column({ space: 16 }) {
          this.GeometryCard()
          this.ContinuityCard()
          this.ProbeDetailCard()
        }
        .width('100%')
        .padding({
          left: 20,
          right: this.activeMetrics.contentPaddingVp,
          top: 20,
          bottom: 24
        })
      }
      .layoutWeight(1)
      .height('100%')
      .scrollBar(BarState.Auto)
    }
    .width('100%')
    .height('100%')
  }

  build() {
    Column() {
      if (this.activeMetrics.layoutMode === 'split-pane') {
        this.SplitShell()
      } else {
        this.CompactShell()
      }
    }
    .id('bootstrapRoot')
    .width('100%')
    .height('100%')
    .backgroundColor($r('app.color.paper_bg'))
    .expandSafeArea(
      [SafeAreaType.SYSTEM, SafeAreaType.CUTOUT],
      [SafeAreaEdge.TOP, SafeAreaEdge.BOTTOM, SafeAreaEdge.START, SafeAreaEdge.END]
    )
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const nextWidth = sanitizeDimensionVp(Number(newArea.width));
      const nextHeight = sanitizeDimensionVp(Number(newArea.height));
      if (Math.abs(nextWidth - this.containerWidthVp) >= 1 || Math.abs(nextHeight - this.containerHeightVp) >= 1) {
        this.containerWidthVp = nextWidth;
        this.containerHeightVp = nextHeight;
      }
    })
  }
}
