// Adapted from Village Colony, copyright (c) 2026 Lucas Riboldi. See META-INF/LICENSE-village-colony.txt.
package com.yumo233.worldbox.sim.internal.colony;

import java.util.Objects;

public enum ResourceType {
    TIMBER(ResourceCategory.NATURAL, ResourceGroup.WOOD, Production.HARVESTED),
    ROCK(ResourceCategory.NATURAL, ResourceGroup.STONE, Production.MINED),
    GRAIN(ResourceCategory.NATURAL, ResourceGroup.CROPS, Production.FARMED),
    ORE(ResourceCategory.NATURAL, ResourceGroup.ORE, Production.MINED);

    public final ResourceCategory category;
    public final ResourceGroup group;
    public final Production production;

    ResourceType(ResourceCategory category, ResourceGroup group, Production production) {
        this.category = category;
        this.group = group;
        this.production = production;
    }
}
