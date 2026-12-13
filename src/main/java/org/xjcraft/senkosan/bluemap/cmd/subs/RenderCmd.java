package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;

import java.util.List;
import java.util.function.Consumer;

public class RenderCmd extends ICmd {

    private final Runnable renderAll;
    private final Consumer<String> renderOne;

    public RenderCmd(Runnable renderAll, Consumer<String> renderOne) {
        super("render", "渲染BlueMap上玩家基地与家的图标", "render");
        this.renderAll = renderAll;
        this.renderOne = renderOne;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        if (args == null || args.length < 1) {
            renderAll.run();
            sender.sendMessage("开始渲染所有玩家基地与家的图标，完成后会另行通知。");
            return true;
        }
        String playerName = args[0];
        renderOne.accept(playerName);
        sender.sendMessage("正在渲染玩家 " + ChatColor.GOLD + playerName + ChatColor.WHITE + " 的基地与家的图标...");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return List.of();
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb render", "渲染所有玩家基地与家的图标");
        this.appendNewLine("/xjb render <player>", "渲染指定玩家基地与家的图标");
    }
}
