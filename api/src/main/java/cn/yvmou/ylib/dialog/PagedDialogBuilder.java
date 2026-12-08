package cn.yvmou.ylib.dialog;

import cn.yvmou.ylib.text.Placeholders;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * 分页多按钮 Dialog 流式构建器（通过 {@link DialogSpec#paged(String, List)} 获取）。
 * <p>
 * 自动完成页码钳制、空列表提示文本、上一页/下一页翻页按钮生成，以及标题/正文/翻页文案中的
 * {@code {page}}、{@code {max_page}}、{@code {total}} 占位符替换。
 * </p>
 *
 * @param <T> 列表元素类型
 */
public final class PagedDialogBuilder<T> {

    /** 单个列表元素渲染时的分页上下文（不可变）。 */
    public static final class PageContext {
        private final int page;
        private final int maxPage;
        private final int pageSize;
        private final int totalItems;
        private final int indexOnPage;
        private final int globalIndex;

        private PageContext(
                int page,
                int maxPage,
                int pageSize,
                int totalItems,
                int indexOnPage,
                int globalIndex
        ) {
            this.page = page;
            this.maxPage = maxPage;
            this.pageSize = pageSize;
            this.totalItems = totalItems;
            this.indexOnPage = indexOnPage;
            this.globalIndex = globalIndex;
        }

        /** 当前页码（1-based，已钳制在 {@code [1, maxPage]}）。 */
        public int page() {
            return page;
        }

        /** 总页数（至少为 1）。 */
        public int maxPage() {
            return maxPage;
        }

        /** 每页条目数。 */
        public int pageSize() {
            return pageSize;
        }

        /** 总条目数。 */
        public int totalItems() {
            return totalItems;
        }

        /** 当前元素在本页中的下标（0-based）。 */
        public int indexOnPage() {
            return indexOnPage;
        }

        /** 当前元素在完整列表中的下标（0-based）。 */
        public int globalIndex() {
            return globalIndex;
        }

        public boolean hasPrev() {
            return page > 1;
        }

        public boolean hasNext() {
            return page < maxPage;
        }
    }

    private String title;
    private String externalTitle;
    private final List<T> items;
    private int page = 1;
    private int pageSize = 10;
    private int columns = DialogSpec.DEFAULT_COLUMNS;
    private int bodyWidth = DialogSpec.DEFAULT_BODY_WIDTH;
    private int buttonWidth = DialogSpec.DEFAULT_BUTTON_WIDTH;
    private boolean canCloseWithEscape = DialogSpec.DEFAULT_CAN_CLOSE_WITH_ESCAPE;
    private boolean pause = DialogSpec.DEFAULT_PAUSE;
    private DialogAfterAction afterAction = DialogSpec.DEFAULT_AFTER_ACTION;
    private int callbackTimeoutSeconds = DialogSpec.DEFAULT_CALLBACK_TIMEOUT_SECONDS;
    private String emptyText = "<#9CA3AF>暂无内容</#9CA3AF>";
    private final List<DialogBody> bodies = new ArrayList<DialogBody>();
    private BiFunction<T, PageContext, DialogButton> itemButtonMapper;
    private final List<DialogButton> extraButtons = new ArrayList<DialogButton>();
    private BiConsumer<Player, Integer> onPageChange;
    private String prevLabel = "<#F3F4F6>◀ 上一页</#F3F4F6>";
    private String nextLabel = "<#F3F4F6>下一页 ▶</#F3F4F6>";
    private String navSound;
    private DialogButton exitButton;

    PagedDialogBuilder(@NotNull String title, @NotNull List<T> items) {
        if (title == null) {
            throw new IllegalArgumentException("title must not be null");
        }
        if (items == null) {
            throw new IllegalArgumentException("items must not be null");
        }
        this.title = title;
        this.items = new ArrayList<T>(items);
    }

    @NotNull
    public PagedDialogBuilder<T> title(@NotNull String title) {
        if (title == null) {
            throw new IllegalArgumentException("title must not be null");
        }
        this.title = title;
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> externalTitle(@Nullable String externalTitle) {
        this.externalTitle = externalTitle;
        return this;
    }

    /** 设置目标页码（1-based，构建时自动钳制至合法范围）。 */
    @NotNull
    public PagedDialogBuilder<T> page(int page) {
        this.page = page;
        return this;
    }

    /** 设置每页条目数（至少为 1）。 */
    @NotNull
    public PagedDialogBuilder<T> pageSize(int pageSize) {
        this.pageSize = Math.max(1, pageSize);
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> columns(int columns) {
        this.columns = Math.max(1, columns);
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> bodyWidth(int bodyWidth) {
        this.bodyWidth = Math.max(40, Math.min(1024, bodyWidth));
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> buttonWidth(int buttonWidth) {
        this.buttonWidth = Math.max(40, Math.min(1024, buttonWidth));
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> canCloseWithEscape(boolean canCloseWithEscape) {
        this.canCloseWithEscape = canCloseWithEscape;
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> pause(boolean pause) {
        this.pause = pause;
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> afterAction(@NotNull DialogAfterAction afterAction) {
        if (afterAction == null) {
            throw new IllegalArgumentException("afterAction must not be null");
        }
        this.afterAction = afterAction;
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> callbackTimeoutSeconds(int seconds) {
        this.callbackTimeoutSeconds = Math.max(1, Math.min(3600, seconds));
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> emptyText(@Nullable String emptyText) {
        this.emptyText = emptyText;
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> bodyText(@NotNull String text) {
        return body(DialogBody.text(text));
    }

    @NotNull
    public PagedDialogBuilder<T> bodyText(@NotNull String text, int width) {
        return body(DialogBody.text(text, width));
    }

    @NotNull
    public PagedDialogBuilder<T> bodyItem(@NotNull ItemStack item) {
        return body(DialogBody.itemStack(item));
    }

    @NotNull
    public PagedDialogBuilder<T> bodyItem(@NotNull DialogBody body) {
        return body(body);
    }

    @NotNull
    public PagedDialogBuilder<T> body(@NotNull DialogBody body) {
        if (body == null) {
            throw new IllegalArgumentException("body must not be null");
        }
        this.bodies.add(body);
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> bodies(@NotNull Collection<DialogBody> bodies) {
        if (bodies != null) {
            for (DialogBody item : bodies) {
                if (item != null) {
                    this.bodies.add(item);
                }
            }
        }
        return this;
    }

    /**
     * 设置单个条目到 {@link DialogButton} 的映射器；返回 {@code null} 时跳过该条目。
     */
    @NotNull
    public PagedDialogBuilder<T> itemButton(@NotNull BiFunction<T, PageContext, DialogButton> mapper) {
        if (mapper == null) {
            throw new IllegalArgumentException("itemButton mapper must not be null");
        }
        this.itemButtonMapper = mapper;
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> extraButton(@NotNull DialogButton button) {
        if (button == null) {
            throw new IllegalArgumentException("extraButton must not be null");
        }
        this.extraButtons.add(button);
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> extraButton(@NotNull String label, @NotNull DialogClickHandler handler) {
        return extraButton(DialogButton.of(label).onClick(handler).build());
    }

    @NotNull
    public PagedDialogBuilder<T> extraButtons(@NotNull Collection<DialogButton> buttons) {
        if (buttons != null) {
            for (DialogButton item : buttons) {
                if (item != null) {
                    this.extraButtons.add(item);
                }
            }
        }
        return this;
    }

    /**
     * 设置翻页回调（参数为玩家与目标 1-based 页码）。仅在设置本回调后自动生成上一页/下一页按钮。
     */
    @NotNull
    public PagedDialogBuilder<T> onPageChange(@Nullable BiConsumer<Player, Integer> onPageChange) {
        this.onPageChange = onPageChange;
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> prevLabel(@NotNull String prevLabel) {
        if (prevLabel == null) {
            throw new IllegalArgumentException("prevLabel must not be null");
        }
        this.prevLabel = prevLabel;
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> nextLabel(@NotNull String nextLabel) {
        if (nextLabel == null) {
            throw new IllegalArgumentException("nextLabel must not be null");
        }
        this.nextLabel = nextLabel;
        return this;
    }

    /** 可选：为上一页 / 下一页按钮设置点击音效。 */
    @NotNull
    public PagedDialogBuilder<T> navSound(@Nullable String navSound) {
        this.navSound = navSound;
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> exitButton(@Nullable DialogButton exitButton) {
        this.exitButton = exitButton;
        return this;
    }

    @NotNull
    public PagedDialogBuilder<T> exitButton(@NotNull String label, @NotNull DialogClickHandler handler) {
        this.exitButton = DialogButton.of(label).onClick(handler).build();
        return this;
    }

    /** 计算按当前 {@code pageSize} 钳制后的当前页码（1-based）。 */
    public int currentPage() {
        return Math.max(1, Math.min(page, maxPage()));
    }

    /** 计算总页数（至少为 1）。 */
    public int maxPage() {
        return Math.max(1, (int) Math.ceil((double) items.size() / pageSize));
    }

    /** 构建不可变 {@link DialogSpec}。 */
    @NotNull
    public DialogSpec build() {
        int maxPg = maxPage();
        int currentPg = Math.max(1, Math.min(page, maxPg));
        Map<String, String> pageVars = new HashMap<String, String>(4);
        pageVars.put("page", Integer.toString(currentPg));
        pageVars.put("max_page", Integer.toString(maxPg));
        pageVars.put("total", Integer.toString(items.size()));

        DialogSpec.Builder spec = DialogSpec.multiAction(Placeholders.apply(title, pageVars))
                .columns(columns)
                .bodyWidth(bodyWidth)
                .buttonWidth(buttonWidth)
                .canCloseWithEscape(canCloseWithEscape)
                .pause(pause)
                .afterAction(afterAction)
                .callbackTimeoutSeconds(callbackTimeoutSeconds);

        if (externalTitle != null) {
            spec.externalTitle(Placeholders.apply(externalTitle, pageVars));
        }

        for (DialogBody body : bodies) {
            if (body.type() == DialogBody.Type.TEXT) {
                String rendered = Placeholders.apply(body.text(), pageVars);
                if (body.width() > 0) {
                    spec.body(DialogBody.text(rendered, body.width()));
                } else {
                    spec.body(DialogBody.text(rendered));
                }
            } else {
                spec.body(body);
            }
        }

        if (items.isEmpty()) {
            if (emptyText != null && !emptyText.trim().isEmpty()) {
                spec.bodyText(Placeholders.apply(emptyText, pageVars));
            }
        } else {
            if (itemButtonMapper == null) {
                throw new IllegalStateException("PagedDialogBuilder requires itemButton(...) when items is non-empty");
            }
            int start = (currentPg - 1) * pageSize;
            int end = Math.min(items.size(), start + pageSize);
            for (int i = start; i < end; i++) {
                PageContext ctx = new PageContext(currentPg, maxPg, pageSize, items.size(), i - start, i);
                DialogButton button = itemButtonMapper.apply(items.get(i), ctx);
                if (button != null) {
                    spec.button(button);
                }
            }
        }

        if (onPageChange != null) {
            final BiConsumer<Player, Integer> navigator = onPageChange;
            if (currentPg > 1) {
                final int prevPage = currentPg - 1;
                DialogButton.Builder prevBtn = DialogButton.of(Placeholders.apply(prevLabel, pageVars))
                        .onClick(new DialogClickHandler() {
                            @Override
                            public void onClick(@NotNull Player player, @NotNull DialogResponse response) {
                                navigator.accept(player, Integer.valueOf(prevPage));
                            }
                        });
                if (navSound != null) {
                    prevBtn.sound(navSound);
                }
                spec.button(prevBtn.build());
            }
            if (currentPg < maxPg) {
                final int nextPage = currentPg + 1;
                DialogButton.Builder nextBtn = DialogButton.of(Placeholders.apply(nextLabel, pageVars))
                        .onClick(new DialogClickHandler() {
                            @Override
                            public void onClick(@NotNull Player player, @NotNull DialogResponse response) {
                                navigator.accept(player, Integer.valueOf(nextPage));
                            }
                        });
                if (navSound != null) {
                    nextBtn.sound(navSound);
                }
                spec.button(nextBtn.build());
            }
        }

        if (!extraButtons.isEmpty()) {
            spec.buttons(extraButtons);
        }

        if (exitButton != null) {
            spec.exitButton(exitButton);
        }

        return spec.build();
    }
}
