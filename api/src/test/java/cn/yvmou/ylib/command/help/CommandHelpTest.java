package cn.yvmou.ylib.command.help;

import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandHelpTest {

    private static CommandHelp sampleHelp(String label, int page) {
        CommandHelp help = CommandHelp.builder("TestPlugin").page(page);
        if (label != null) {
            help.commandLabel(label);
        }
        for (int i = 1; i <= 10; i++) {
            help.entry("/pq cmd" + i, "命令 " + i);
        }
        return help;
    }

    private static List<String> runCommands(BaseComponent[] comps) {
        List<String> out = new ArrayList<String>();
        for (BaseComponent root : comps) {
            collectRunCommands(root, out);
        }
        return out;
    }

    private static void collectRunCommands(BaseComponent comp, List<String> out) {
        ClickEvent click = comp.getClickEvent();
        if (click != null && click.getAction() == ClickEvent.Action.RUN_COMMAND) {
            out.add(click.getValue());
        }
        if (comp.getExtra() != null) {
            for (BaseComponent child : comp.getExtra()) {
                collectRunCommands(child, out);
            }
        }
    }

    @Test
    void bareAndPrefixedLabelsEmitCleanPaginationCommands() {
        assertEquals("/pq help 2", sampleHelp("pq", 1).pageCommand(2));
        assertEquals("/pq help 2", sampleHelp("/pq", 1).pageCommand(2));
        assertEquals("/pq help 2", sampleHelp("/pq help", 1).pageCommand(2));
        assertEquals("/pq help 2", sampleHelp("pq help", 1).pageCommand(2));
        assertEquals("/pq help 2", sampleHelp("  //pq   HELP  ", 1).pageCommand(2));
        assertEquals("/help 2", sampleHelp(null, 1).pageCommand(2));
        assertEquals("/help 2", sampleHelp("/help", 1).pageCommand(2));
    }

    @Test
    void footerComponentsAndConsoleLineAgreeOnPageCommands() {
        CommandHelp page1 = sampleHelp("/pq help", 1);
        List<String> page1Clicks = runCommands(page1.footerComponents());
        assertEquals(1, page1Clicks.size());
        assertEquals("/pq help 2", page1Clicks.get(0));

        List<String> page1Lines = page1.lines();
        String footerLine = page1Lines.get(page1Lines.size() - 1);
        assertTrue(footerLine.contains("/pq help 2"), "footer should contain '/pq help 2', got: " + footerLine);

        CommandHelp page2 = sampleHelp("pq", 2);
        List<String> page2Clicks = runCommands(page2.footerComponents());
        assertEquals(1, page2Clicks.size());
        assertEquals("/pq help 1", page2Clicks.get(0));

        CommandHelp noLabel = sampleHelp(null, 1);
        List<String> noLabelClicks = runCommands(noLabel.footerComponents());
        assertEquals(1, noLabelClicks.size());
        assertEquals("/help 2", noLabelClicks.get(0));
    }
}
