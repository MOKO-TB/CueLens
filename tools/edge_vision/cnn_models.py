"""轻量 CNN 结构与 ONNX 导出包装（景别 3 分类 / 美学 0..1 回归共用骨干）。

骨干：N 层 Conv(k=3, s=2, p=1) + ReLU（默认通道 3→16→32→48），
      → GlobalAveragePool → Flatten → Gemm(C_last→输出维度)
输入：1 x 3 x 48 x 48（RGB，/255，NCHW）。默认 3 层配置 FP32 参数量 19,107，INT8 权重约 19KB。
"""
from __future__ import annotations

from typing import Sequence, Tuple

import torch
import torch.nn as nn

INPUT_SIZE = 48
CHANNELS: Tuple[int, ...] = (16, 32, 48)


class TinyConvBackbone(nn.Module):
    def __init__(self, channels: Sequence[int] = CHANNELS) -> None:
        super().__init__()
        convs = []
        prev = 3
        for c in channels:
            convs.append(nn.Conv2d(prev, int(c), kernel_size=3, stride=2, padding=1))
            prev = int(c)
        self.convs = nn.ModuleList(convs)
        self.relu = nn.ReLU(inplace=True)
        self.pool = nn.AdaptiveAvgPool2d(1)
        self.flatten = nn.Flatten()

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        for conv in self.convs:
            x = self.relu(conv(x))
        return self.flatten(self.pool(x))


class ShotScaleNet(nn.Module):
    """3 类景别分类：输出 logits [N, 3]，类别顺序 WIDE, MEDIUM, CLOSE_UP。"""

    def __init__(self, num_classes: int = 3, channels: Sequence[int] = CHANNELS, dropout: float = 0.15) -> None:
        super().__init__()
        self.backbone = TinyConvBackbone(channels)
        self.dropout = nn.Dropout(dropout)
        self.head = nn.Linear(int(channels[-1]), num_classes)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        return self.head(self.dropout(self.backbone(x)))


class ShotScaleExport(nn.Module):
    """ONNX 导出包装：同时输出 logits 与 probs=softmax(logits)。"""

    def __init__(self, net: ShotScaleNet) -> None:
        super().__init__()
        self.net = net

    def forward(self, x: torch.Tensor):
        logits = self.net(x)
        return logits, torch.softmax(logits, dim=1)


class AestheticNet(nn.Module):
    """美学分回归：输出原始 logit [N, 1]（训练时用 BCEWithLogits 对照 0..1 人工均分）。"""

    def __init__(self, channels: Sequence[int] = CHANNELS, dropout: float = 0.1) -> None:
        super().__init__()
        self.backbone = TinyConvBackbone(channels)
        self.dropout = nn.Dropout(dropout)
        self.head = nn.Linear(int(channels[-1]), 1)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        return self.head(self.dropout(self.backbone(x)))


class AestheticExport(nn.Module):
    """ONNX 导出包装：输出 score01 = sigmoid(logit) ∈ (0,1)，端侧映射为 round(score01*100)。"""

    def __init__(self, net: AestheticNet) -> None:
        super().__init__()
        self.net = net

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        return torch.sigmoid(self.net(x))


def count_parameters(model: nn.Module) -> int:
    return sum(p.numel() for p in model.parameters())
