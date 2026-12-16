package com.andrei1058.bedwars.sidebar.paper263;

import com.andrei1058.spigot.sidebar.*;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.*;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.*;

/** Bukkit scoreboard provider for servers whose CraftBukkit package is unversioned. */
public final class Paper263SidebarProvider extends SidebarProvider {
    private static volatile Method numberFormatSetter;
    private static volatile Object blankNumberFormat;
    private static volatile boolean numberFormatResolved;
    private static volatile boolean numberFormatWarningLogged;

    private static void hideSidebarNumbers(Objective objective) {
        if (!numberFormatResolved) {
            synchronized (Paper263SidebarProvider.class) {
                if (!numberFormatResolved) {
                    try {
                        Class<?> numberFormat = Class.forName("io.papermc.paper.scoreboard.numbers.NumberFormat");
                        blankNumberFormat = numberFormat.getMethod("blank").invoke(null);
                        numberFormatSetter = Objective.class.getMethod("numberFormat", numberFormat);
                    } catch (ReflectiveOperationException | LinkageError error) {
                        warnNumberFormat(error);
                    }
                    numberFormatResolved = true;
                }
            }
        }

        Method setter = numberFormatSetter;
        if (setter == null) return;
        try {
            setter.invoke(objective, blankNumberFormat);
        } catch (ReflectiveOperationException | LinkageError error) {
            numberFormatSetter = null;
            warnNumberFormat(error);
        }
    }

    private static void warnNumberFormat(Throwable error) {
        synchronized (Paper263SidebarProvider.class) {
            if (numberFormatWarningLogged) return;
            numberFormatWarningLogged = true;
        }
        Bukkit.getLogger().warning("[BedWars] Could not hide Paper sidebar score numbers: " + error.getMessage());
    }

    @Override public Sidebar createSidebar(SidebarLine title, Collection<SidebarLine> lines, Collection<PlaceholderProvider> placeholders) {
        return new PaperSidebar(title, lines, placeholders);
    }
    @Override public SidebarObjective createObjective(@NotNull WrappedSidebar sidebar, String name, boolean health, SidebarLine title, int type) {
        return new PaperObjective((PaperSidebar) sidebar, name, health, title);
    }
    @Override public ScoreLine createScoreLine(WrappedSidebar sidebar, SidebarLine line, int score, String color) {
        return new PaperScore((PaperSidebar) sidebar, line, score, color);
    }
    @Override public void sendScore(@NotNull WrappedSidebar sidebar, String playerName, int score) {
        SidebarObjective objective = sidebar.getHealthObjective();
        if (objective == null) return;
        for (Player receiver : sidebar.getReceivers()) {
            Scoreboard board = ((PaperSidebar) sidebar).board(receiver);
            if (board == null) continue;
            Objective target = board.getObjective(objective.getName());
            if (target != null) {
                if (target.getDisplaySlot() == DisplaySlot.SIDEBAR) hideSidebarNumbers(target);
                target.getScore(playerName).setScore(score);
            }
        }
    }
    @Override public VersionedTabGroup createPlayerTab(WrappedSidebar sidebar, String identifier, SidebarLine prefix,
            SidebarLine suffix, PlayerTab.PushingRule pushingRule, PlayerTab.NameTagVisibility visibility,
            @Nullable Collection<PlaceholderProvider> placeholders) {
        return new PaperTab((PaperSidebar) sidebar, identifier, prefix, suffix, pushingRule, visibility, placeholders);
    }
    @Override public void sendHeaderFooter(Player player, String header, String footer) {
        try {
            Method method = player.getClass().getMethod("setPlayerListHeaderFooter", String.class, String.class);
            method.invoke(player, header, footer);
        } catch (ReflectiveOperationException ignored) {
            // Header/footer support is optional; sidebar objectives and team prefixes remain available.
        }
    }

    private static final class PaperSidebar extends WrappedSidebar {
        private final Map<UUID, Scoreboard> boards = new HashMap<>();
        PaperSidebar(SidebarLine title, Collection<SidebarLine> lines, Collection<PlaceholderProvider> placeholders) { super(title, lines, placeholders); }
        Scoreboard board(Player player) { return boards.get(player.getUniqueId()); }
        Scoreboard createBoard(Player player) {
            Scoreboard board = boards.get(player.getUniqueId());
            if (board == null) {
                board = Bukkit.getScoreboardManager().getNewScoreboard();
                boards.put(player.getUniqueId(), board);
                player.setScoreboard(board);
            }
            return board;
        }
        @Override public void add(Player player) { createBoard(player); super.add(player); }
        @Override public void remove(Player player) {
            super.remove(player);
            boards.remove(player.getUniqueId());
            if (player.isOnline()) player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        }
    }

    private static final class PaperObjective implements SidebarObjective {
        private final PaperSidebar sidebar;
        private final String name;
        private final boolean health;
        private SidebarLine title;
        private String rendered = "";
        PaperObjective(PaperSidebar sidebar, String name, boolean health, SidebarLine title) { this.sidebar=sidebar; this.name=name; this.health=health; this.title=title; }
        @Override public void setTitle(SidebarLine title) { this.title=title; }
        @Override public SidebarLine getTitle() { return title; }
        @Override public void sendCreate(Player player) {
            refreshTitle();
            Scoreboard board=sidebar.createBoard(player);
            Objective objective=board.getObjective(name);
            if(objective==null) objective=board.registerNewObjective(name,"dummy");
            if(!health) hideSidebarNumbers(objective);
            objective.setDisplayName(rendered);
            objective.setDisplaySlot(health ? ("health".equalsIgnoreCase(name) ? DisplaySlot.PLAYER_LIST : DisplaySlot.BELOW_NAME) : DisplaySlot.SIDEBAR);
        }
        @Override public void sendUpdate() {
            refreshTitle();
            for(Player player:sidebar.getReceivers()) {
                Scoreboard board=sidebar.board(player); if(board==null) continue;
                Objective objective=board.getObjective(name);
                if(objective!=null) {
                    if(!health) hideSidebarNumbers(objective);
                    objective.setDisplayName(rendered);
                }
            }
        }
        @Override public void sendRemove(Player player) {
            Scoreboard board=sidebar.board(player); if(board==null)return;
            Objective objective=board.getObjective(name); if(objective!=null)objective.unregister();
        }
        @Override public String getName(){return name;}
        @Override public boolean refreshTitle(){
            Player subject=sidebar.getReceivers().isEmpty()?null:sidebar.getReceivers().getFirst();
            String value=title.getTrimReplacePlaceholders(subject,256,sidebar.getPlaceholders());
            if(value==null)value="";
            rendered=ChatColor.translateAlternateColorCodes('&',value);
            return true;
        }
    }

    private static final class PaperScore implements ScoreLine {
        private final PaperSidebar sidebar;
        private final String entry;
        private final int initialScore;
        private final String teamName;
        private SidebarLine line;
        private int score;
        private String content="";
        PaperScore(PaperSidebar sidebar, SidebarLine line, int score, String color) {
            this.sidebar=sidebar; this.line=line; this.score=score; this.initialScore=score;
            this.entry=color; this.teamName="bw"+Integer.toHexString(color.hashCode());
        }
        private String render(Player player) {
            String value=line.getTrimReplacePlaceholders(player,256,sidebar.getPlaceholders());
            if(value==null)value="";
            String scoreText=line.getTrimReplacePlaceholdersScore(player,64,sidebar.getPlaceholders());
            if(scoreText!=null&&!scoreText.isEmpty())value+=scoreText;
            return ChatColor.translateAlternateColorCodes('&',value);
        }
        private void apply(Player player) {
            Scoreboard board=sidebar.createBoard(player);
            Team team=board.getTeam(teamName); if(team==null)team=board.registerNewTeam(teamName);
            if(!team.hasEntry(entry))team.addEntry(entry);
            String text=content;
            team.setPrefix(text.length()>64?text.substring(0,64):text);
            team.setSuffix(text.length()>64?text.substring(64,Math.min(text.length(),128)):"");
            Objective objective=board.getObjective("Sidebar");
            if(objective!=null) {
                hideSidebarNumbers(objective);
                objective.getScore(entry).setScore(score);
            }
        }
        @Override public SidebarLine getLine(){return line;}
        @Override public void setLine(SidebarLine line){this.line=line;refreshContent();sendUpdateToAllReceivers();}
        @Override public int getScoreAmount(){return score;}
        @Override public void setScoreAmount(int score){this.score=score; for(Player p:sidebar.getReceivers())apply(p);}
        @Override public void sendCreateToAllReceivers(){for(Player p:sidebar.getReceivers())sendCreate(p);}
        @Override public void sendCreate(Player player){content=render(player);apply(player);}
        @Override public boolean setContent(SidebarLine line){this.line=line;return refreshContent();}
        @Override public void sendUpdateToAllReceivers(){for(Player p:sidebar.getReceivers())sendUpdate(p);}
        @Override public void sendUpdate(Player player){content=render(player);apply(player);}
        @Override public void sendRemoveToAllReceivers(){for(Player p:sidebar.getReceivers())sendRemove(p);}
        @Override public void sendRemove(Player player){Scoreboard board=sidebar.board(player);if(board==null)return;board.resetScores(entry);Team team=board.getTeam(teamName);if(team!=null)team.unregister();}
        @Override public String getColor(){return entry;}
        @Override public boolean refreshContent(){String value=render(sidebar.getReceivers().isEmpty()?null:sidebar.getReceivers().getFirst());if(value.equals(content))return false;content=value;return true;}
        @Override public int compareTo(@NotNull ScoreLine other){return Integer.compare(other.getScoreAmount(),score);}
    }

    private static final class PaperTab implements VersionedTabGroup {
        private final PaperSidebar sidebar; private final String identifier; private final SidebarLine prefix,suffix;
        private final Collection<PlaceholderProvider> placeholders; private Player subject;
        private PlayerTab.PushingRule pushing; private PlayerTab.NameTagVisibility visibility;
        PaperTab(PaperSidebar sidebar,String identifier,SidebarLine prefix,SidebarLine suffix,PlayerTab.PushingRule pushing,
                 PlayerTab.NameTagVisibility visibility,Collection<PlaceholderProvider> placeholders){
            this.sidebar=sidebar;this.identifier=identifier;this.prefix=prefix;this.suffix=suffix;this.pushing=pushing;this.visibility=visibility;
            this.placeholders=placeholders==null?Collections.emptyList():placeholders;
        }
        @Override public void add(Player player){subject=player;for(Player receiver:sidebar.getReceivers())apply(receiver,player);}
        @Override public void remove(Player player){for(Player receiver:sidebar.getReceivers()){Scoreboard b=sidebar.board(receiver);if(b!=null){Team t=b.getTeam(identifier);if(t!=null)t.removeEntry(player.getName());}}}
        @Override public void setSubject(Player player){subject=player;}
        @Override public Player getSubject(){return subject;}
        @Override public void setPushingRule(PlayerTab.PushingRule rule){pushing=rule;sendUpdateToReceivers();}
        @Override public void setNameTagVisibility(PlayerTab.NameTagVisibility value){visibility=value;sendUpdateToReceivers();}
        @Override public String getIdentifier(){return identifier;}
        @Override public void sendCreateToPlayer(Player player){Scoreboard b=sidebar.board(player);if(b!=null)team(b);}
        @Override public void sendUserCreateToReceivers(Player player){for(Player receiver:sidebar.getReceivers())apply(receiver,player);}
        @Override public void sendUpdateToReceivers(){for(Player receiver:sidebar.getReceivers())if(subject!=null)apply(receiver,subject);}
        @Override public void sendRemoveToReceivers(){for(Player receiver:sidebar.getReceivers()){Scoreboard b=sidebar.board(receiver);if(b!=null){Team t=b.getTeam(identifier);if(t!=null)t.unregister();}}}
        @Override public boolean refreshContent(){sendUpdateToReceivers();return true;}
        private Team team(Scoreboard board){Team t=board.getTeam(identifier);if(t==null)t=board.registerNewTeam(identifier);String p=prefix.getTrimReplacePlaceholders(subject,64,placeholders),s=suffix.getTrimReplacePlaceholders(subject,64,placeholders);t.setPrefix(ChatColor.translateAlternateColorCodes('&',p==null?"":p));t.setSuffix(ChatColor.translateAlternateColorCodes('&',s==null?"":s));return t;}
        private void apply(Player receiver,Player player){Scoreboard b=sidebar.board(receiver);if(b==null)return;Team t=team(b);if(!t.hasEntry(player.getName()))t.addEntry(player.getName());}
    }
}
