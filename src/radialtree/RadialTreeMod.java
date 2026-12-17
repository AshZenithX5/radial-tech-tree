package radialtree;

import arc.Core;
import arc.Events;
import arc.math.Mathf;
import arc.math.geom.Rect;
import arc.scene.Element;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Reflect;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.content.TechTree;
import mindustry.ctype.UnlockableContent;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.game.EventType.UnlockEvent;
import mindustry.mod.Mod;
import mindustry.type.Item;
import mindustry.type.ItemStack;
import mindustry.type.SectorPreset;
import mindustry.ui.dialogs.ResearchDialog;
import mindustry.ui.dialogs.ResearchDialog.TechTreeNode;
import mindustry.ui.layout.RadialTreeLayout;

public class RadialTreeMod extends Mod {

    @Override
    public void init() {
        Events.on(ClientLoadEvent.class, e -> {
            // 1. Полностью убираем "ресы за ресы" (РЗР)
            TechTree.all.each(node -> {
                if (node.content instanceof Item) {
                    node.requirements = ItemStack.empty;
                }
            });

            // 2. Свободная камера без границ
            Element view = Reflect.get(ResearchDialog.class, Vars.ui.research, "view");
            if (view != null) {
                view.update(() -> {
                    try {
                        Rect bounds = Reflect.get(view, "bounds");
                        if (bounds != null) {
                            bounds.set(-12000f, -12000f, 24000f, 24000f);
                        }
                    } catch (Exception ignored) {
                    }
                });
            }

            // 3. Перестраиваем древо при открытии и переключении планет
            Vars.ui.research.shown(() -> Core.app.post(() -> applyRadialTree(Vars.ui.research)));
            Vars.ui.research.clicked(() -> Core.app.post(() -> applyRadialTree(Vars.ui.research)));
        });

        Events.on(UnlockEvent.class, e -> {
            if (e.content instanceof Item item && item.techNode != null) {
                item.techNode.content.unlock();
            }
        });
    }

    private void applyRadialTree(ResearchDialog dialog) {
        TechTreeNode rootNode = Reflect.get(ResearchDialog.class, dialog, "root");
        ObjectSet<TechTreeNode> nodes = Reflect.get(ResearchDialog.class, dialog, "nodes");

        if (rootNode == null || nodes == null) return;

        // 1. Разбираем центральную кучу у Ядра: Осколок по разным сторонам света
        rebalanceRootBranches(rootNode);

        // 2. Строим базовый круговой граф
        RadialTreeLayout layout = new RadialTreeLayout();
        layout.layout(rootNode);

        // 3. Масштабируем круг и жестко разводим стартовые ветки от центра
        float scale = 0.30f;
        for (TechTreeNode n : nodes) {
            n.x *= scale;
            n.y *= scale;
        }

        // Жестко фиксируем Ядро строго в (0, 0), а всех его прямых детей разводим по кругу радиусом 155px
        rootNode.x = 0f;
        rootNode.y = 0f;
        if (rootNode.children != null && rootNode.children.length > 0) {
            int count = rootNode.children.length;
            for (int i = 0; i < count; i++) {
                TechTreeNode child = rootNode.children[i];
                float angle = (360f / count) * i + 25f;
                float targetX = Mathf.cosDeg(angle) * 155f;
                float targetY = Mathf.sinDeg(angle) * 155f;
                float shiftX = targetX - child.x;
                float shiftY = targetY - child.y;
                shiftSubtree(child, shiftX, shiftY);
            }
        }

        // 4. Раскладываем все узлы по уникальным ячейкам сетки 68x68px (ни одна иконка не перекроет другую!)
        snapToUniqueGrid(rootNode, nodes, 68f);
    }

    // Сдвигаем всю ветку вместе с её родителем, чтобы линии не ломались и ветки не пересекались
    private void shiftSubtree(TechTreeNode node, float dx, float dy) {
        node.x += dx;
        node.y += dy;
        if (node.children != null) {
            for (TechTreeNode child : node.children) {
                shiftSubtree(child, dx, dy);
            }
        }
    }

    // Привязка к невидимой сетке с проверкой занятых клеток: гарантирует 0 наложений иконок
    private void snapToUniqueGrid(TechTreeNode root, ObjectSet<TechTreeNode> nodes, float cellSize) {
        ObjectSet<Long> occupied = new ObjectSet<>();
        root.x = 0f;
        root.y = 0f;
        occupied.add(packCell(0, 0));

        // Сортируем узлы по расстоянию от центра (сначала ближние к ядру, потом дальние)
        Seq<TechTreeNode> sorted = nodes.toSeq();
        sorted.sort((a, b) -> Float.compare(Mathf.dst2(a.x, a.y), Mathf.dst2(b.x, b.y)));

        for (TechTreeNode n : sorted) {
            if (n == root) continue;

            int gx = Math.round(n.x / cellSize);
            int gy = Math.round(n.y / cellSize);

            // Не даем никому занять центр (0,0) и соседние с ядром клетки
            if (Math.abs(gx) <= 1 && Math.abs(gy) <= 1) {
                gx = gx >= 0 ? 2 : -2;
                gy = gy >= 0 ? 2 : -2;
            }

            // Если клетка уже занята другой иконкой — ищем ближайшую свободную по спирали наружу
            if (occupied.contains(packCell(gx, gy))) {
                int bestX = gx, bestY = gy;
                float bestDist = Float.MAX_VALUE;
                for (int r = 1; r <= 12; r++) {
                    for (int ox = -r; ox <= r; ox++) {
                        for (int oy = -r; oy <= r; oy++) {
                            if (Math.abs(ox) != r && Math.abs(oy) != r) continue;
                            int cx = gx + ox;
                            int cy = gy + oy;
                            if (Math.abs(cx) <= 1 && Math.abs(cy) <= 1) continue;
                            if (!occupied.contains(packCell(cx, cy))) {
                                float d = Mathf.dst2(ox, oy) + (Mathf.dst2(cx, cy) < Mathf.dst2(gx, gy) ? 4f : 0f);
                                if (d < bestDist) {
                                    bestDist = d;
                                    bestX = cx;
                                    bestY = cy;
                                }
                            }
                        }
                    }
                    if (bestDist < Float.MAX_VALUE) break;
                }
                gx = bestX;
                gy = bestY;
            }

            occupied.add(packCell(gx, gy));
            n.x = gx * cellSize;
            n.y = gy * cellSize;
        }
    }

    private long packCell(int x, int y) {
        return (((long) x) << 32) | (y & 0xffffffffL);
    }

    private void rebalanceRootBranches(TechTreeNode root) {
        if (root.children == null || root.children.length <= 4) return;

        TechTreeNode conveyorNode = findChild(root, Blocks.conveyor);
        TechTreeNode drillNode = findChild(root, Blocks.mechanicalDrill);
        TechTreeNode duoNode = findChild(root, Blocks.duo);
        TechTreeNode copperNode = findChild(root, Items.copper);

        Seq<TechTreeNode> rootList = new Seq<>(root.children);
        Seq<TechTreeNode> keptAtRoot = new Seq<>(TechTreeNode.class);

        for (TechTreeNode child : rootList) {
            if (child.node == null) {
                keptAtRoot.add(child);
                continue;
            }
            UnlockableContent c = child.node.content;

            if (c == Blocks.conveyor || c == Blocks.mechanicalDrill || c == Blocks.duo || c == Items.copper) {
                keptAtRoot.add(child);
            } else if (c instanceof SectorPreset && duoNode != null) {
                attachChild(duoNode, child);
            } else if (copperNode != null && c instanceof Item) {
                attachChild(copperNode, child);
            } else if (drillNode != null && (c == Blocks.graphitePress || c == Blocks.kiln || c == Blocks.siliconSmelter)) {
                attachChild(drillNode, child);
            } else if (conveyorNode != null && (c == Blocks.junction || c == Blocks.router || c == Blocks.mechanicalPump || c == Blocks.powerNode || c == Blocks.copperWall)) {
                attachChild(conveyorNode, child);
            } else if (duoNode != null) {
                attachChild(duoNode, child);
            } else {
                keptAtRoot.add(child);
            }
        }

        root.children = keptAtRoot.toArray();
    }

    private TechTreeNode findChild(TechTreeNode parent, UnlockableContent content) {
        if (parent.children == null) return null;
        for (TechTreeNode child : parent.children) {
            if (child.node != null && child.node.content == content) {
                return child;
            }
        }
        return null;
    }

    private void attachChild(TechTreeNode newParent, TechTreeNode child) {
        child.parent = newParent;
        Seq<TechTreeNode> list = newParent.children == null
                ? new Seq<>(TechTreeNode.class)
                : new Seq<>(newParent.children);
        if (!list.contains(child)) {
            list.add(child);
        }
        newParent.children = list.toArray();
    }
}
