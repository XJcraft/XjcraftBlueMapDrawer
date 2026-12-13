package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.command.CommandSender;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;

import java.util.List;

public class ReloadConfigCmd extends ICmd {

    private final Runnable reload;

    public ReloadConfigCmd(Runnable reload) {
        super("reload", "重新加载配置并重绘标记", "reload");
        this.reload = reload;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        reload.run();
        sender.sendMessage("配置已重新加载，正在重绘标记。");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return List.of();
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb reload", "重新加载配置并重绘标记");
    }
}
