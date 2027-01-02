package com.yumo233.worldbox.net;

import java.util.List;

/** 服务端预览的简要结果和费用，确认凭据由回包单独携带。 */
public record PreviewInfo(String summary, List<Cost> costs) {
    static final int SUMMARY_LIMIT = 512;
    static final int COST_LIMIT = 16;
    static final int RESOURCE_LIMIT = 32;

    public PreviewInfo {
        summary = summary == null ? "" : summary;
        costs = List.copyOf(costs);
        if (costs.size() > COST_LIMIT) throw new IllegalArgumentException("预览费用项目过多。");
    }

    public record Cost(String resource, int amount) {
        public Cost {
            if (resource == null || resource.isBlank() || resource.length() > RESOURCE_LIMIT || amount < 0) {
                throw new IllegalArgumentException("预览费用数据无效。");
            }
        }
    }
}
