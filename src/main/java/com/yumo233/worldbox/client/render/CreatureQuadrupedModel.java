package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.CreatureEntity;

import net.minecraft.client.model.QuadrupedModel;
import net.minecraft.client.model.geom.ModelPart;

/**
 * 四足野兽模型（ADR 0024 ① 档：只用原版模型层）。
 *
 * <p>为什么要有这个薄子类：原版 {@code QuadrupedModel} 的那个「绑定模型层 + 幼体参数」构造器是
 * <b>protected</b> 的，外部不能直接 new；它又是唯一一个「只认部位名、不认具体实体类型」的四足模型
 * （原版 {@code SheepModel} / {@code WolfModel} 的泛型绑死在 {@code Sheep} / {@code Wolf} 上，
 * 渲染不了我们自己的实体）。所以这里继承一层、把构造器开成 public，几何形状仍然完全来自
 * 原版烘焙层（{@code ModelLayers.SHEEP} / {@code ModelLayers.WOLF}），一个顶点都没有自己造。</p>
 *
 * <p>四个幼体参数只影响幼体的缩放与头部偏移，成年野兽不读它们。</p>
 */
public class CreatureQuadrupedModel extends QuadrupedModel<CreatureEntity> {

    public CreatureQuadrupedModel(ModelPart root, boolean scaleHead, float babyYHeadOffset,
                                  float babyZHeadOffset, float babyHeadScale, float babyBodyScale,
                                  int bodyYOffset) {
        super(root, scaleHead, babyYHeadOffset, babyZHeadOffset, babyHeadScale, babyBodyScale,
                bodyYOffset);
    }
}
