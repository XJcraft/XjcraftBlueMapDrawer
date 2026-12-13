package org.xjcraft.senkosan.bluemap.cmd.subs;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.xjcraft.senkosan.bluemap.cmd.ICmd;
import org.xjcraft.senkosan.bluemap.cmd.XBMCommandHandler;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class HelpCmd extends ICmd {

    private final Supplier<XBMCommandHandler> handlerSupplier;

    public HelpCmd(Supplier<XBMCommandHandler> handlerSupplier) {
        super("help", "获取提示", "help");
        this.handlerSupplier = handlerSupplier;
    }

    @Override
    public boolean onCommand(CommandSender sender, String[] args) {
        XBMCommandHandler handler = handlerSupplier.get();
        if (args == null || args.length == 0) {
            sender.sendMessage(handler.getSubCmdsUsages());
            return true;
        }
        String cmdName = args[0].toLowerCase();
        ICmd cmd = handler.getSubCommand(cmdName);
        if (cmd == null || !cmd.hasPermission(sender)) {
            sender.sendMessage(ChatColor.RED + "没有找到指令" + cmdName);
            return true;
        }
        sender.sendMessage(cmd.getCmdUsage());
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, String[] args) {
        XBMCommandHandler handler = handlerSupplier.get();
        if (args == null || args.length == 0) {
            return handler.getSubCommandsMap().entrySet().stream()
                    .filter(e -> e.getValue().hasPermission(sender))
                    .map(Map.Entry::getKey)
                    .collect(Collectors.toList());
        }
        String prefix = args[0].toLowerCase();
        return handler.getSubCommandsMap().entrySet().stream()
                .filter(e -> e.getKey().startsWith(prefix) && e.getValue().hasPermission(sender))
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
    }

    @Override
    protected void editHelpMessage() {
        this.appendNewLine("/xjb help <子指令>", "获取指令的使用方法（不许套娃）");
    }
}
