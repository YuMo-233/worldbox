# Item 442 P0 — ArchiGenX API 备忘录

> 由 scripts/archigenx-api-notes.sh 在 GitHub Actions 里用 javap 生成（本机不起 JVM，全部上 CI）。
> jar：archigenx-1.7.0-release-mc1.21.1-neoforge.jar，SHA-256 见 scripts/fetch-archigenx.sh。
> 生成时间：2026-12-19T07:55:12Z

P0 只验证「依赖能挂上、世界能跑、API 可调」。下列签名是 P1/P2 接入 com.archigenx.gen.* 时的依据，
覆盖 Generator / Assembly / BuildingTemplate / TemplateLibrary 等关键类及其嵌套类。

## com.archigenx.gen.Assembly

```java
Compiled from "Assembly.java"
public final class com.archigenx.gen.Assembly {
  public static final java.lang.String STONE;
  public static final java.lang.String WHITE;
  public static final java.lang.String LOG;
  public static final java.lang.String GLASS;
  public static final java.lang.String DIORITE;
  public static final java.lang.String STAIRS;
  public static final java.lang.String SLAB;
  public static final java.lang.String ROOF_SLAB;
  public static final java.lang.String GABLE_WALL;
  public static final java.lang.String TRAPDOOR;
  public static final java.lang.String DOOR;
  public static final java.lang.String PLANKS;
  public static final java.lang.String FENCE;
  public static final java.lang.String SPRUCE_STAIRS;
  public static java.util.List<com.archigenx.gen.Assembly$McBlock> sampleComponent(com.archigenx.gen.BuildingTemplate, java.lang.String);
  public static com.archigenx.gen.Assembly$Result build(java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell>, com.archigenx.gen.FacadePlacement$Placement);
  public static com.archigenx.gen.Assembly$Result build(java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell>, com.archigenx.gen.FacadePlacement$Placement, com.archigenx.gen.BuildingTemplate);
}
```

## com.archigenx.gen.Assembly$McBlock

```java
Compiled from "Assembly.java"
public final class com.archigenx.gen.Assembly$McBlock {
  public final java.lang.String kind;
  public final int x;
  public final int y;
  public final int z;
  public java.lang.String axis;
  public double yaw;
  public java.lang.String facing;
  public final java.lang.String shape;
  public final java.lang.String half;
  public final java.lang.String doorHalf;
  public final java.lang.String blockId;
  public java.lang.String decoration;
  public java.util.Map<java.lang.String, java.lang.String> state;
  public boolean isRoof();
}
```

## com.archigenx.gen.Assembly$Result

```java
Compiled from "Assembly.java"
public final class com.archigenx.gen.Assembly$Result extends java.lang.Record {
  public com.archigenx.gen.Assembly$Result(java.util.List<com.archigenx.gen.Assembly$McBlock>, int, int);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.util.List<com.archigenx.gen.Assembly$McBlock> blocks();
  public int width();
  public int depth();
}
```

## com.archigenx.gen.BuildingTemplate

```java
Compiled from "BuildingTemplate.java"
public final class com.archigenx.gen.BuildingTemplate {
  public static final com.archigenx.gen.BuildingTemplate DEFAULT;
  public final java.lang.String id;
  public final java.lang.String name;
  public final java.lang.String roof;
  public final java.lang.String eaves;
  public final java.lang.String gable;
  public final java.lang.String roofStyle;
  public final java.lang.String floor;
  public final java.lang.String ceiling;
  public static final java.lang.String DEFAULT_EAVES;
  public static final java.lang.String DEFAULT_GABLE;
  public final int width;
  public final int height;
  public static java.util.Map<java.lang.String, com.google.gson.JsonObject> initialTemplates();
  public static synchronized void reloadSaved(java.nio.file.Path, java.util.function.Consumer<com.archigenx.gen.BuildingTemplate>, java.util.function.BiConsumer<java.nio.file.Path, java.lang.Exception>);
  public void visitBlockStates(java.util.function.BiConsumer<java.lang.String, java.util.Map<java.lang.String, java.lang.String>>);
  public void visitDecorations(java.util.function.Consumer<java.lang.String>);
  public com.archigenx.gen.BuildingTemplate(java.lang.String, com.google.gson.JsonObject);
  public static boolean validRoofStyle(java.lang.String);
  public static com.archigenx.gen.BuildingTemplate[] values();
  public static com.archigenx.gen.BuildingTemplate byId(java.lang.String);
  public java.lang.String toString();
  public java.lang.String displayName(java.lang.String);
  public double cellSize();
  public java.lang.String materialBlock(java.lang.String);
}
```

## com.archigenx.gen.BuildingTemplate$Cell

```java
Compiled from "BuildingTemplate.java"
final class com.archigenx.gen.BuildingTemplate$Cell extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int x();
  public int y();
  public int z();
  public java.lang.String block();
  public java.util.Map<java.lang.String, java.lang.String> state();
  public java.lang.String role();
  public java.lang.String decoration();
}
```

## com.archigenx.gen.BuildingTemplate$SavedFile

```java
Compiled from "BuildingTemplate.java"
final class com.archigenx.gen.BuildingTemplate$SavedFile extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.lang.String json();
  public com.archigenx.gen.BuildingTemplate template();
}
```

## com.archigenx.gen.CaptureRules

```java
Compiled from "CaptureRules.java"
public final class com.archigenx.gen.CaptureRules {
  public static com.google.gson.JsonObject capture(net.minecraft.server.level.ServerLevel, net.minecraft.core.BlockPos, net.minecraft.core.BlockPos, net.minecraft.core.Direction, int, java.lang.String);
  public static boolean canPass(net.minecraft.world.level.block.state.BlockState, net.minecraft.core.Direction, int);
  public static void validateDecoration(java.lang.String);
  public static void restore(net.minecraft.world.level.block.entity.BlockEntity, java.lang.String, net.minecraft.world.level.Level);
  public static boolean material(java.lang.String, java.lang.String);
}
```

## com.archigenx.gen.CaptureRules$Invalid

```java
Compiled from "CaptureRules.java"
public final class com.archigenx.gen.CaptureRules$Invalid extends java.lang.IllegalArgumentException {
  public final net.minecraft.core.BlockPos position;
  public com.archigenx.gen.CaptureRules$Invalid(net.minecraft.core.BlockPos, java.lang.String);
}
```

## com.archigenx.gen.ComponentData

```java
Compiled from "ComponentData.java"
public final class com.archigenx.gen.ComponentData {
  public static final int MAX_TRIM_DEPTH;
  public static final java.util.List<java.lang.String> TYPES;
  public static final java.util.List<java.lang.String> ROOF_MATERIALS;
  public static final java.util.List<java.lang.String> MATERIALS;
  public static boolean validDepth(int);
  public static boolean paired(java.lang.String);
  public static java.lang.String title(java.lang.String);
  public static java.lang.String string(com.google.gson.JsonObject, java.lang.String);
  public static com.google.gson.JsonObject part(java.lang.String, int, int, com.google.gson.JsonArray);
  public static com.google.gson.JsonObject emptyTemplate(java.lang.String);
  public static void upgradeRoof(com.google.gson.JsonObject);
  public static void fillBody(com.google.gson.JsonArray, int, int);
  public static boolean complete(com.google.gson.JsonObject);
  public static void put(com.google.gson.JsonObject, java.lang.String, java.lang.String, com.google.gson.JsonObject);
  public static com.archigenx.gen.BuildingTemplate roofPreview(com.google.gson.JsonObject);
  public static com.archigenx.gen.BuildingTemplate preview(com.google.gson.JsonObject);
}
```

## com.archigenx.gen.FacadeLayout

```java
Compiled from "FacadeLayout.java"
public final class com.archigenx.gen.FacadeLayout {
  public static final java.lang.String F;
  public static final java.lang.String W;
  public static final java.lang.String P;
  public static com.archigenx.gen.FacadeLayout$Layout strictLayout(int, int, java.lang.String);
  public static com.archigenx.gen.FacadeLayout$Layout strictLayout(int, int);
  public static com.archigenx.gen.FacadeLayout$Layout layoutFacadeNoPillars(int, int);
  public static com.archigenx.gen.FacadeLayout$Layout layoutUnitsOnly(int, int);
  public static com.archigenx.gen.FacadeLayout$Layout layoutFacade(int, int, boolean, java.lang.String);
  public static com.archigenx.gen.FacadeLayout$Layout layoutFacade(int, int);
}
```

## com.archigenx.gen.FacadeLayout$Layout

```java
Compiled from "FacadeLayout.java"
public final class com.archigenx.gen.FacadeLayout$Layout extends java.lang.Record {
  public com.archigenx.gen.FacadeLayout$Layout(int, int, java.lang.String, java.util.List<java.lang.String>, java.util.List<com.archigenx.gen.FacadeLayout$Piece>, java.util.List<java.lang.Integer>, java.lang.String, int, boolean);
  public java.lang.String signature();
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int length();
  public int fWidth();
  public java.lang.String mode();
  public java.util.List<java.lang.String> parts();
  public java.util.List<com.archigenx.gen.FacadeLayout$Piece> pieces();
  public java.util.List<java.lang.Integer> joins();
  public java.lang.String branch();
  public int fCount();
  public boolean symmetric();
}
```

## com.archigenx.gen.FacadeLayout$Piece

```java
Compiled from "FacadeLayout.java"
public final class com.archigenx.gen.FacadeLayout$Piece extends java.lang.Record {
  public com.archigenx.gen.FacadeLayout$Piece(java.lang.String, int, int);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.lang.String kind();
  public int start();
  public int end();
}
```

## com.archigenx.gen.FacadePlacement

```java
Compiled from "FacadePlacement.java"
public final class com.archigenx.gen.FacadePlacement {
  public static com.archigenx.gen.FacadePlacement$Placement place(java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell>, int);
}
```

## com.archigenx.gen.FacadePlacement$Face

```java
Compiled from "FacadePlacement.java"
public final class com.archigenx.gen.FacadePlacement$Face extends java.lang.Enum<com.archigenx.gen.FacadePlacement$Face> {
  public static final com.archigenx.gen.FacadePlacement$Face SOUTH;
  public static final com.archigenx.gen.FacadePlacement$Face NORTH;
  public static final com.archigenx.gen.FacadePlacement$Face EAST;
  public static final com.archigenx.gen.FacadePlacement$Face WEST;
  public static com.archigenx.gen.FacadePlacement$Face[] values();
  public static com.archigenx.gen.FacadePlacement$Face valueOf(java.lang.String);
}
```

## com.archigenx.gen.FacadePlacement$Placement

```java
Compiled from "FacadePlacement.java"
public final class com.archigenx.gen.FacadePlacement$Placement extends java.lang.Record {
  public com.archigenx.gen.FacadePlacement$Placement(java.util.List<com.archigenx.gen.FacadePlacement$Run>, java.util.Set<java.lang.String>, java.util.List<java.util.List<java.lang.String>>, java.util.Set<java.lang.String>, int, int, java.util.Set<java.lang.String>);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.util.List<com.archigenx.gen.FacadePlacement$Run> runs();
  public java.util.Set<java.lang.String> facade();
  public java.util.List<java.util.List<java.lang.String>> unitCells();
  public java.util.Set<java.lang.String> overlaps();
  public int units();
  public int blankRuns();
  public java.util.Set<java.lang.String> outside();
}
```

## com.archigenx.gen.FacadePlacement$Run

```java
Compiled from "FacadePlacement.java"
public final class com.archigenx.gen.FacadePlacement$Run extends java.lang.Record {
  public com.archigenx.gen.FacadePlacement$Run(java.lang.String, java.util.List<java.lang.String>, com.archigenx.gen.FacadeLayout$Layout, com.archigenx.gen.FacadePlacement$Face);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.lang.String orientation();
  public java.util.List<java.lang.String> cells();
  public com.archigenx.gen.FacadeLayout$Layout layout();
  public com.archigenx.gen.FacadePlacement$Face face();
}
```

## com.archigenx.gen.Foundation

```java
Compiled from "Foundation.java"
final class com.archigenx.gen.Foundation {
}
```

## com.archigenx.gen.Foundation$Gap

```java
Compiled from "Foundation.java"
final class com.archigenx.gen.Foundation$Gap extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public net.minecraft.core.BlockPos top();
  public int groundY();
}
```

## com.archigenx.gen.Foundation$Result

```java
Compiled from "Foundation.java"
final class com.archigenx.gen.Foundation$Result extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int placed();
  public java.lang.String material();
  public int unsupported();
}
```

## com.archigenx.gen.GableRoof

```java
Compiled from "GableRoof.java"
final class com.archigenx.gen.GableRoof {
}
```

## com.archigenx.gen.GableRoof$End

```java
Compiled from "GableRoof.java"
final class com.archigenx.gen.GableRoof$End extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int x();
  public int z();
  public int dx();
  public int dz();
  public int width();
}
```

## com.archigenx.gen.GableRoof$Result

```java
Compiled from "GableRoof.java"
final class com.archigenx.gen.GableRoof$Result extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.util.List<com.archigenx.gen.Roof$RoofBlock> blocks();
  public java.util.List<com.archigenx.gen.GableRoof$Wall> walls();
}
```

## com.archigenx.gen.GableRoof$Wall

```java
Compiled from "GableRoof.java"
final class com.archigenx.gen.GableRoof$Wall extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int x();
  public int y();
  public int z();
}
```

## com.archigenx.gen.Generator

```java
Compiled from "Generator.java"
public final class com.archigenx.gen.Generator {
  public static final org.slf4j.Logger LOGGER;
  public static com.archigenx.gen.Generator$Result build(net.minecraft.server.level.ServerLevel, net.minecraft.core.BlockPos, com.archigenx.gen.Generator$Params);
  public static com.archigenx.gen.Generator$Plan plan(com.archigenx.gen.Generator$Params);
  public static com.google.gson.JsonArray blueprint(long);
  public static com.archigenx.gen.Generator$Plan plan(com.google.gson.JsonArray, com.archigenx.gen.Generator$Params, com.archigenx.gen.BuildingTemplate);
  public static com.archigenx.gen.Generator$Result place(net.minecraft.server.level.ServerLevel, net.minecraft.core.BlockPos, com.archigenx.gen.Generator$Plan);
  public static com.archigenx.gen.Generator$Result place(net.minecraft.server.level.ServerLevel, net.minecraft.core.BlockPos, com.archigenx.gen.Generator$Plan, java.util.Map<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState>);
  public static net.minecraft.world.level.block.state.BlockState previewState(com.archigenx.gen.Assembly$McBlock);
}
```

## com.archigenx.gen.Generator$Build

```java
Compiled from "Generator.java"
final class com.archigenx.gen.Generator$Build {
}
```

## com.archigenx.gen.Generator$Params

```java
Compiled from "Generator.java"
public final class com.archigenx.gen.Generator$Params extends java.lang.Record {
  public com.archigenx.gen.Generator$Params(long, double, int);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public long seed();
  public double cell();
  public int facadeWidth();
}
```

## com.archigenx.gen.Generator$Plan

```java
Compiled from "Generator.java"
public final class com.archigenx.gen.Generator$Plan extends java.lang.Record {
  public com.archigenx.gen.Generator$Plan(java.util.List<com.archigenx.gen.Assembly$McBlock>, int, int, int, int);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.util.List<com.archigenx.gen.Assembly$McBlock> blocks();
  public int offsetX();
  public int offsetZ();
  public int components();
  public int entranceIndex();
}
```

## com.archigenx.gen.Generator$Result

```java
Compiled from "Generator.java"
public final class com.archigenx.gen.Generator$Result extends java.lang.Record {
  public com.archigenx.gen.Generator$Result(int, int, int, int, java.lang.String);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int blocks();
  public int containerSkips();
  public int cleared();
  public int components();
  public java.lang.String foundationSummary();
}
```

## com.archigenx.gen.Interior

```java
Compiled from "Interior.java"
public final class com.archigenx.gen.Interior {
  public static java.util.List<int[]> cells(java.util.List<com.archigenx.gen.Assembly$McBlock>);
}
```

## com.archigenx.gen.PlanRotation

```java
Compiled from "PlanRotation.java"
public final class com.archigenx.gen.PlanRotation {
  public static com.archigenx.gen.Generator$Plan normalize(com.archigenx.gen.Generator$Plan);
  public static com.archigenx.gen.Generator$Plan rotateClockwise(com.archigenx.gen.Generator$Plan);
}
```

## com.archigenx.gen.PreviewAnchor

```java
Compiled from "PreviewAnchor.java"
public final class com.archigenx.gen.PreviewAnchor {
  public static com.archigenx.gen.PreviewAnchor$Footprint of(int[], int[]);
  public static com.archigenx.gen.PreviewAnchor$Footprint of(java.util.List<com.archigenx.gen.Assembly$McBlock>, int, int);
  public static double[] direction(net.minecraft.world.entity.Entity, float);
}
```

## com.archigenx.gen.PreviewAnchor$Footprint

```java
Compiled from "PreviewAnchor.java"
public final class com.archigenx.gen.PreviewAnchor$Footprint {
  public int minX();
  public int maxX();
  public int minZ();
  public int maxZ();
  public int[] anchor(double, double);
}
```

## com.archigenx.gen.Roof

```java
Compiled from "Roof.java"
public final class com.archigenx.gen.Roof {
  public static java.util.List<com.archigenx.gen.Roof$RoofBlock> build(java.util.Set<java.lang.String>, int);
  public static java.util.List<com.archigenx.gen.Roof$RoofBlock> build(java.util.Set<java.lang.String>, int, int);
}
```

## com.archigenx.gen.Roof$Edge

```java
Compiled from "Roof.java"
final class com.archigenx.gen.Roof$Edge extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int fromX();
  public int fromZ();
  public int toX();
  public int toZ();
  public java.lang.String dir();
}
```

## com.archigenx.gen.Roof$Piece

```java
Compiled from "Roof.java"
final class com.archigenx.gen.Roof$Piece extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public double x1();
  public double z1();
  public double x2();
  public double z2();
  public boolean horizontal();
  public int sign();
}
```

## com.archigenx.gen.Roof$RoofBlock

```java
Compiled from "Roof.java"
public final class com.archigenx.gen.Roof$RoofBlock extends java.lang.Record {
  public com.archigenx.gen.Roof$RoofBlock(int, int, int, java.lang.String, java.lang.String, boolean, java.lang.String, boolean);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int x();
  public int z();
  public int y();
  public java.lang.String facing();
  public java.lang.String shape();
  public boolean slab();
  public java.lang.String half();
  public boolean gableEdge();
}
```

## com.archigenx.gen.RoomFaces

```java
Compiled from "RoomFaces.java"
public final class com.archigenx.gen.RoomFaces {
  public static java.util.List<com.archigenx.gen.RoomFaces$Face> extract(java.lang.String);
  public static java.util.List<com.archigenx.gen.RoomFaces$Face> extract(com.google.gson.JsonArray);
}
```

## com.archigenx.gen.RoomFaces$Face

```java
Compiled from "RoomFaces.java"
public final class com.archigenx.gen.RoomFaces$Face extends java.lang.Record {
  public com.archigenx.gen.RoomFaces$Face(java.lang.String, java.util.List<double[]>, double, double[]);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.lang.String id();
  public java.util.List<double[]> boundary();
  public double area();
  public double[] centroid();
}
```

## com.archigenx.gen.RoomOps

```java
Compiled from "RoomOps.java"
public final class com.archigenx.gen.RoomOps {
  public static java.util.List<com.archigenx.gen.RoomOps$Room> buildRooms(java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell>, double);
  public static boolean addEntrance(java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell>, double);
  public static java.util.List<java.lang.String> connect(java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell>, double);
}
```

## com.archigenx.gen.RoomOps$1Option

```java
Compiled from "RoomOps.java"
final class com.archigenx.gen.RoomOps$1Option extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int[] cube();
  public int length();
  public boolean window();
}
```

## com.archigenx.gen.RoomOps$Entrance

```java
Compiled from "RoomOps.java"
final class com.archigenx.gen.RoomOps$Entrance extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int x();
  public int z();
  public boolean added();
}
```

## com.archigenx.gen.RoomOps$Room

```java
Compiled from "RoomOps.java"
public final class com.archigenx.gen.RoomOps$Room extends java.lang.Record {
  public com.archigenx.gen.RoomOps$Room(java.lang.String, java.util.List<int[]>, double, java.util.List<java.lang.String>, java.util.Map<java.lang.String, java.lang.String>);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.lang.String roomId();
  public java.util.List<int[]> cells();
  public double area();
  public java.util.List<java.lang.String> boundary();
  public java.util.Map<java.lang.String, java.lang.String> boundaryColors();
}
```

## com.archigenx.gen.SurfaceLayers

```java
Compiled from "SurfaceLayers.java"
public final class com.archigenx.gen.SurfaceLayers {
  public static com.archigenx.gen.SurfaceLayers$Layers build(java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell>, com.archigenx.gen.FacadePlacement$Placement);
}
```

## com.archigenx.gen.SurfaceLayers$Layers

```java
Compiled from "SurfaceLayers.java"
public final class com.archigenx.gen.SurfaceLayers$Layers extends java.lang.Record {
  public com.archigenx.gen.SurfaceLayers$Layers(java.util.Set<java.lang.String>, java.util.Set<java.lang.String>, java.util.List<java.util.List<java.lang.String>>, java.util.Set<java.lang.String>);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.util.Set<java.lang.String> pillars();
  public java.util.Set<java.lang.String> facade();
  public java.util.List<java.util.List<java.lang.String>> facadeUnits();
  public java.util.Set<java.lang.String> overlaps();
}
```

## com.archigenx.gen.TemplateConnections

```java
Compiled from "TemplateConnections.java"
public final class com.archigenx.gen.TemplateConnections implements net.minecraft.world.level.BlockGetter {
  public net.minecraft.world.level.block.state.BlockState getBlockState(net.minecraft.core.BlockPos);
  public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(net.minecraft.core.BlockPos);
  public net.minecraft.world.level.material.FluidState getFluidState(net.minecraft.core.BlockPos);
  public int getMinBuildHeight();
  public int getHeight();
  public static int[] preview(net.minecraft.server.level.ServerLevel, net.minecraft.core.BlockPos, com.archigenx.gen.Generator$Plan);
  public static int[] sample(net.minecraft.world.level.Level, java.util.List<com.archigenx.gen.Assembly$McBlock>);
}
```

## com.archigenx.gen.TemplateFiles

```java
Compiled from "TemplateFiles.java"
public final class com.archigenx.gen.TemplateFiles {
  public static com.archigenx.gen.BuildingTemplate[] refresh();
  public static void validate(com.archigenx.gen.BuildingTemplate);
}
```

## com.archigenx.gen.TemplateLibrary

```java
Compiled from "TemplateLibrary.java"
public final class com.archigenx.gen.TemplateLibrary {
  public static com.archigenx.gen.TemplateLibrary server();
  public static void closeServer();
  public com.archigenx.gen.TemplateLibrary(java.nio.file.Path);
  public void refresh();
  public long revision();
  public com.archigenx.gen.BuildingTemplate get(java.lang.String);
  public com.archigenx.gen.BuildingTemplate first();
  public java.lang.String preferredId(java.util.UUID);
  public com.archigenx.gen.BuildingTemplate placementDefault(java.util.UUID);
  public void setPlacementDefault(java.util.UUID, java.lang.String, long) throws java.io.IOException;
  public boolean bundled(java.lang.String);
  public com.google.gson.JsonObject document(java.lang.String);
  public com.google.gson.JsonObject parts();
  public com.google.gson.JsonObject snapshot();
  public java.lang.String capture(com.google.gson.JsonObject) throws java.io.IOException;
  public java.lang.String edit(java.lang.String, java.lang.String, java.lang.String, java.lang.String, long) throws java.io.IOException;
}
```

## com.archigenx.gen.ThinRooms

```java
Compiled from "ThinRooms.java"
public final class com.archigenx.gen.ThinRooms {
  public static com.archigenx.gen.ThinRooms$Result remove(com.google.gson.JsonArray, double);
  public static com.archigenx.gen.ThinRooms$Result remove(com.google.gson.JsonArray);
}
```

## com.archigenx.gen.ThinRooms$Line

```java
Compiled from "ThinRooms.java"
final class com.archigenx.gen.ThinRooms$Line extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.lang.String id();
  public com.google.gson.JsonObject component();
  public double[] start();
  public double[] end();
  public double[] direction();
  public double[] midpoint();
}
```

## com.archigenx.gen.ThinRooms$Merge

```java
Compiled from "ThinRooms.java"
public final class com.archigenx.gen.ThinRooms$Merge extends java.lang.Record {
  public com.archigenx.gen.ThinRooms$Merge(java.lang.String, java.lang.String);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.lang.String roomId();
  public java.lang.String intoRoomId();
}
```

## com.archigenx.gen.ThinRooms$Result

```java
Compiled from "ThinRooms.java"
public final class com.archigenx.gen.ThinRooms$Result extends java.lang.Record {
  public com.archigenx.gen.ThinRooms$Result(java.util.List<com.google.gson.JsonObject>, java.util.List<com.archigenx.gen.RoomFaces$Face>, java.util.List<java.lang.String>, java.util.List<com.archigenx.gen.ThinRooms$Merge>);
  public com.google.gson.JsonArray componentsArray();
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.util.List<com.google.gson.JsonObject> components();
  public java.util.List<com.archigenx.gen.RoomFaces$Face> rooms();
  public java.util.List<java.lang.String> removedRoomIds();
  public java.util.List<com.archigenx.gen.ThinRooms$Merge> merges();
}
```

## com.archigenx.gen.VoxelOps

```java
Compiled from "VoxelOps.java"
public final class com.archigenx.gen.VoxelOps {
  public static java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell> singleDoors(java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell>);
  public static java.util.Set<java.lang.String> exteriorWalls(java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell>);
}
```

## com.archigenx.gen.Voxelizer

```java
Compiled from "Voxelizer.java"
public final class com.archigenx.gen.Voxelizer {
  public static final java.lang.String WALL;
  public static final java.lang.String WINDOW;
  public static final java.lang.String DOOR;
  public static final java.lang.String JUNCTION;
  public static com.archigenx.gen.Voxelizer$Result build(java.lang.String, double);
  public static com.archigenx.gen.Voxelizer$Result build(com.google.gson.JsonArray, double);
  public static com.google.gson.JsonArray componentsOf(com.google.gson.JsonObject);
  public static java.util.List<double[]> componentPolyline(com.google.gson.JsonObject);
}
```

## com.archigenx.gen.Voxelizer$Cell

```java
Compiled from "Voxelizer.java"
public final class com.archigenx.gen.Voxelizer$Cell extends java.lang.Record {
  public com.archigenx.gen.Voxelizer$Cell(int, int, java.lang.String);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public int ix();
  public int iy();
  public java.lang.String color();
}
```

## com.archigenx.gen.Voxelizer$Polyline

```java
Compiled from "Voxelizer.java"
final class com.archigenx.gen.Voxelizer$Polyline extends java.lang.Record {
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.lang.String category();
  public java.util.List<double[]> points();
}
```

## com.archigenx.gen.Voxelizer$Result

```java
Compiled from "Voxelizer.java"
public final class com.archigenx.gen.Voxelizer$Result extends java.lang.Record {
  public com.archigenx.gen.Voxelizer$Result(java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell>, int, int, int, int, int);
  public final java.lang.String toString();
  public final int hashCode();
  public final boolean equals(java.lang.Object);
  public java.util.Map<java.lang.String, com.archigenx.gen.Voxelizer$Cell> cells();
  public int minX();
  public int minY();
  public int maxX();
  public int maxY();
  public int components();
}
```

