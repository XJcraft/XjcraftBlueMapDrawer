package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;
import org.xjcraft.senkosan.bluemap.visibility.PlayerVisibility;

import java.util.List;

public class ShowCmd extends ICmd {

    private final PlayerVisibility visibility;

    public ShowCmd(PlayerVisibility visibility) {
        super("show", "在卫星地图上显示自己");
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
        visibility.show(player.getUniqueId());
        sender.sendMessage("等会卫星地图上应该会显示您了，可能需要几秒钟。");
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1, 1);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        return List.of();
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb show", "在卫星地图上显示自己");
    }
}
