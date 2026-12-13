package com.yumo233.worldbox.sim;

import java.util.UUID;

/**
 * 模拟日结算产生的一条通知（ADR 0027 第 2 节端口数据）。
 *
 * <p>模拟核心结算待办后要把产出的通知交回宿主派发，原先直接引用
 * {@code advisor.PendingOrders.Notice}。为让 sim 不 import 外部包，落成 sim 自己的值类型：
 * 端口签名只带 {@code UUID} 与文本，不含外部类型。</p>
 */
public record SimNotice(UUID playerId, String message) {
}
