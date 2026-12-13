package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.command.CommandSender;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;

import java.util.List;

public class RemoveMarkerSetCmd extends ICmd {

    private final Runnable clearAll;

    public RemoveMarkerSetCmd(Runnable clearAll) {
        super("remove", "删除标记集", "remove");
        this.clearAll = clearAll;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        clearAll.run();
        sender.sendMessage("所有家与基地标记已清空。");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return List.of();
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb remove", "删除所有标记");
    }
}
