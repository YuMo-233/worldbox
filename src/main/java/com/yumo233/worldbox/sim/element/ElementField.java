package com.yumo233.worldbox.sim.element;

import com.yumo233.worldbox.sim.internal.SimRandom;

/**
 * 二维元素场（Item 694 bucket：650 让 2D 模拟读得到元素状态）。
 *
 * <p>每个格存一个 {@link Element}。{@link #reactPass} 做一次「相邻格查反应表」的扫描，
 * 结果确定（吃 {@link SimRandom}，不吃帧率）；跑多轮即支持元素连锁（649）。
 * 3D 方块层把元素状态投影到这里，2D 模拟层从这里读危害/肥力，两层共用一张场。</p>
 *
 * <p>本类不做 IO、不碰原版方块，是可独立单测的纯逻辑。</p>
 */
public final class ElementField {

    private final int width;
    private final int height;
    private final Element[] cells;

    public ElementField(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("field size must be positive");
        }
        this.width = width;
        this.height = height;
        this.cells = new Element[width * height];
        java.util.Arrays.fill(this.cells, Element.NONE);
    }

    public int width() { return this.width; }

    public int height() { return this.height; }

    public boolean inBounds(int x, int z) {
        return x >= 0 && x < this.width && z >= 0 && z < this.height;
    }

    public Element get(int x, int z) {
        if (!inBounds(x, z)) {
            return Element.NONE;
        }
        return this.cells[z * this.width + x];
    }

    public void set(int x, int z, Element element) {
        if (!inBounds(x, z)) {
            return;
        }
        this.cells[z * this.width + x] = element == null ? Element.NONE : element;
    }

    public void fill(Element element) {
        java.util.Arrays.fill(this.cells, element == null ? Element.NONE : element);
    }

    /** 数某个元素出现的格数。 */
    public int count(Element element) {
        int n = 0;
        for (Element e : this.cells) {
            if (e == element) {
                n++;
            }
        }
        return n;
    }

    /**
     * 跑一轮反应：对每个「活性」元素格，看四邻有没有定义的反应，有就按权重抽签落地。
     *
     * @param seed 世界种子
     * @param seq  第几轮（让同 seed 不同轮抽签不同，但完全确定）
     * @return 本轮实际发生的反应次数
     */
    public int reactPass(long seed, int seq) {
        int applied = 0;
        Element[] next = this.cells.clone();
        int idx = 0;
        for (int z = 0; z < this.height; z++) {
            for (int x = 0; x < this.width; x++, idx++) {
                Element from = this.cells[idx];
                if (from == Element.NONE) {
                    continue;
                }
                int[] dx = {1, 0, -1, 0};
                int[] dz = {0, 1, 0, -1};
                for (int d = 0; d < 4; d++) {
                    int nx = x + dx[d];
                    int nz = z + dz[d];
                    if (!inBounds(nx, nz)) {
                        continue;
                    }
                    Element to = this.cells[nz * this.width + nx];
                    var outcomes = ElementReactionTable.react(from, to);
                    if (outcomes.isEmpty()) {
                        continue;
                    }
                    ElementReaction pick = pick(outcomes, SimRandom.unit(seed, idx, seq, d));
                    next[idx] = pick.self();
                    next[nz * this.width + nx] = pick.neighbor();
                    applied++;
                    break;
                }
            }
        }
        this.cells = next;
        return applied;
    }

    /** 跑 {@code passes} 轮反应（连锁），返回总反应次数。 */
    public int reactChained(long seed, int passes) {
        int total = 0;
        for (int p = 0; p < passes; p++) {
            total += reactPass(seed, p);
        }
        return total;
    }

    private static ElementReaction pick(java.util.List<ElementReaction> outcomes, double roll) {
        double total = 0.0d;
        for (ElementReaction o : outcomes) {
            total += o.weight();
        }
        double target = roll * total;
        double acc = 0.0d;
        for (ElementReaction o : outcomes) {
            acc += o.weight();
            if (target < acc) {
                return o;
            }
        }
        return outcomes.get(outcomes.size() - 1);
    }
}
