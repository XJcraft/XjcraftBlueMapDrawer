package org.xjcraft.senkosan.bluemap.listener;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.jim.bukkit.audit.Status;
import org.jim.bukkit.audit.apply.StatusChangeEvent;
import org.xjcraft.senkosan.bluemap.XJCraftBaseHomeBlueMapDrawer;

public class AuditStatusChangeListener implements Listener {

    private final XJCraftBaseHomeBlueMapDrawer plugin;

    public AuditStatusChangeListener(XJCraftBaseHomeBlueMapDrawer plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAuditStatusChange(StatusChangeEvent event) {
        Status status = event.getStatus();
        if (Status.APPLIED.equals(status) || Status.UNAPPLIED.equals(status)) {
            return;
        }
        plugin.renderOne(event.getPlayer().getName());
    }
}
