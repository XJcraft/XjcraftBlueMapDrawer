package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;
import org.xjcraft.senkosan.bluemap.visibility.PlayerVisibility;

import java.util.List;

public class HideCmd extends ICmd {

    private final PlayerVisibility visibility;

    public HideCmd(PlayerVisibility visibility) {
        super("hide", "在卫星地图上隐藏自己");
        this.visibility = visibility;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("只有玩家才能执行该命令！");
            return true;
        }
        if (!visibility.available()) {
            String reason = visibility.unavailableReason();
            sender.sendMessage(reason != null ? reason : "当前无法操作地图可见性，请联系管理员。");
            return true;
        }
        visibility.hide(player.getUniqueId());
        sender.sendMessage("您的在线图标已从卫星地图上隐藏，若正在显示，几秒内会消失。");
        player.playSound(player.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 1, 1);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return List.of();
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb hide", "在卫星地图上隐藏自己");
    }
}
