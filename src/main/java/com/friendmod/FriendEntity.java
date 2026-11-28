package com.friendmod;

import net.minecraft.block.BlockState;
import net.minecraft.block.CropBlock;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.ai.goal.LookAroundGoal;
import net.minecraft.entity.ai.goal.LookAtEntityGoal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.EndermanEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.mob.ZombifiedPiglinEntity;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.ChickenEntity;
import net.minecraft.entity.passive.CowEntity;
import net.minecraft.entity.passive.PigEntity;
import net.minecraft.entity.passive.RabbitEntity;
import net.minecraft.entity.passive.SheepEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.ItemScatterer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Сам Друг: его "мозг", задания и разговоры.
 */
public class FriendEntity extends PathAwareEntity {

    // ===================== Что Друг умеет делать =====================

    public enum Task { FOLLOW, STAY, GATHER, HUNT, HARVEST, DELIVER }

    public enum Resource {
        //     что (вин. п.)  чего (род. п.)  сколько  инструмент           нужен воздух  радиус
        WOOD ("дерево",       "дерева",       16,      Items.IRON_AXE,      false,        16, 10),
        STONE("камень",       "камня",        32,      Items.IRON_PICKAXE,  true,         12, 6),
        COAL ("уголь",        "угля",         8,       Items.IRON_PICKAXE,  true,         20, 12),
        IRON ("железо",       "железа",       6,       Items.IRON_PICKAXE,  true,         20, 12);

        final String what, ofWhat;
        final int goal;
        final Item tool;
        final boolean needsAir;
        final int rangeH, rangeV;

        Resource(String what, String ofWhat, int goal, Item tool, boolean needsAir, int rangeH, int rangeV) {
            this.what = what; this.ofWhat = ofWhat; this.goal = goal; this.tool = tool;
            this.needsAir = needsAir; this.rangeH = rangeH; this.rangeV = rangeV;
        }

        boolean matches(BlockState s) {
            return switch (this) {
                case WOOD -> s.isIn(BlockTags.LOGS);
                case STONE -> s.isIn(BlockTags.BASE_STONE_OVERWORLD);
                case COAL -> s.isIn(BlockTags.COAL_ORES);
                case IRON -> s.isIn(BlockTags.IRON_ORES);
            };
        }
    }

    private static final int BREAK_TIME = 20;   // сколько тиков (1/20 сек) ломается блок
    private static final int HUNT_GOAL = 3;     // сколько животных добыть

    // ===================== Память Друга =====================

    private UUID ownerUuid;
    private final SimpleInventory inventory = new SimpleInventory(27);
    private Task task = Task.FOLLOW;
    private Resource resource = Resource.WOOD;
    private BlockPos targetBlock;
    private LivingEntity targetMob;
    private final Set<BlockPos> blacklist = new HashSet<>();
    private int progress, breakTimer, stuckTimer, searchCooldown, attackCooldown, repathTimer, deliverTimer;
    private String pendingReply;
    private int replyDelay;

    public FriendEntity(EntityType<? extends PathAwareEntity> type, World world) {
        super(type, world);
        this.setPersistent(); // не исчезает сам по себе
        this.setEquipmentDropChance(EquipmentSlot.MAINHAND, 0f);
    }

    public static DefaultAttributeContainer.Builder createFriendAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 40.0)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.3)
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE, 3.0)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 48.0);
    }

    @Override
    protected void initGoals() {
        this.goalSelector.add(0, new SwimGoal(this));
        this.goalSelector.add(8, new LookAtEntityGoal(this, PlayerEntity.class, 8.0f));
        this.goalSelector.add(9, new LookAroundGoal(this));
    }

    // ===================== Хозяин =====================

    public PlayerEntity getOwner() {
        return ownerUuid == null ? null : getWorld().getPlayerByUuid(ownerUuid);
    }

    public boolean isOwner(PlayerEntity player) {
        return ownerUuid == null || ownerUuid.equals(player.getUuid());
    }

    public void claimOwner(PlayerEntity player) {
        if (ownerUuid == null) ownerUuid = player.getUuid();
    }

    // Хозяин не может случайно ударить Друга
    @Override
    public boolean damage(DamageSource source, float amount) {
        if (source.getAttacker() instanceof PlayerEntity p && p.getUuid().equals(ownerUuid)) return false;
        return super.damage(source, amount);
    }

    @Override
    public void onDeath(DamageSource damageSource) {
        if (!getWorld().isClient) {
            ItemScatterer.spawn(getWorld(), this, inventory);
            say("Ой... я погиб. Призови меня снова командой /friend");
        }
        super.onDeath(damageSource);
    }

    // ===================== Главный цикл (20 раз в секунду) =====================

    @Override
    protected void mobTick() {
        super.mobTick();
        if (attackCooldown > 0) attackCooldown--;
        if (replyDelay > 0 && --replyDelay == 0 && pendingReply != null) {
            say(pendingReply);
            pendingReply = null;
        }
        if (age % 40 == 0 && getHealth() < getMaxHealth()) heal(1.0f);

        PlayerEntity owner = getOwner();
        switch (task) {
            case FOLLOW -> tickFollow(owner);
            case STAY -> tickStay();
            case GATHER -> tickGather();
            case HUNT -> tickHunt();
            case HARVEST -> tickHarvest();
            case DELIVER -> tickDeliver(owner);
        }
    }

    private void setTask(Task newTask) {
        task = newTask;
        targetBlock = null;
        targetMob = null;
        progress = 0;
        breakTimer = 0;
        stuckTimer = 0;
        searchCooldown = 0;
        repathTimer = 0;
        deliverTimer = 0;
        blacklist.clear();
        getNavigation().stop();
    }

    // ---------- Идти за хозяином и защищать ----------
    private void tickFollow(PlayerEntity owner) {
        equip(Items.IRON_SWORD);
        if (owner == null) return;

        if (targetMob != null && (!targetMob.isAlive() || targetMob.squaredDistanceTo(owner) > 20 * 20)) targetMob = null;
        if (targetMob == null && age % 10 == 0) targetMob = findMonsterNear(owner, 10);
        if (targetMob != null) {
            fight(targetMob);
            return;
        }

        double d = squaredDistanceTo(owner);
        if (d > 32 * 32) {
            teleportTo(owner);
        } else if (d > 3 * 3) {
            if (--repathTimer <= 0) {
                getNavigation().startMovingTo(owner, 1.1);
                repathTimer = 10;
            }
        } else {
            getNavigation().stop();
            getLookControl().lookAt(owner, 30f, 30f);
        }
    }

    // ---------- Стоять на месте ----------
    private void tickStay() {
        equip(Items.IRON_SWORD);
        if (targetMob != null && (!targetMob.isAlive() || squaredDistanceTo(targetMob) > 12 * 12)) targetMob = null;
        if (targetMob == null && age % 10 == 0) targetMob = findMonsterNear(this, 6);
        if (targetMob != null) fight(targetMob);
        else getNavigation().stop();
    }

    // ---------- Добывать блоки (дерево, камень, руда) ----------
    private void tickGather() {
        equip(resource.tool);
        pickupItems();

        if (progress >= resource.goal || isInventoryFull()) {
            finishWork("Готово! Несу тебе " + resource.what + ".");
            return;
        }
        if (targetBlock != null && !resource.matches(getWorld().getBlockState(targetBlock))) {
            targetBlock = null; // кто-то уже сломал
        }
        if (targetBlock == null) {
            if (--searchCooldown > 0) return;
            searchCooldown = 20;
            targetBlock = findBlock();
            breakTimer = 0;
            stuckTimer = 0;
            if (targetBlock == null) {
                if (progress > 0) {
                    finishWork("Больше не вижу " + resource.ofWhat + " рядом. Несу то, что нашёл.");
                } else {
                    say("Не вижу тут " + resource.ofWhat + "... Отведи меня туда, где оно есть.");
                    setTask(Task.FOLLOW);
                }
                return;
            }
        }
        if (workOnBlock(targetBlock, 25.0)) {
            breakTimer++;
            if (breakTimer % 5 == 0) swingHand(Hand.MAIN_HAND);
            getWorld().setBlockBreakingInfo(getId(), targetBlock, Math.min(9, breakTimer * 10 / BREAK_TIME));
            if (breakTimer >= BREAK_TIME) {
                getWorld().setBlockBreakingInfo(getId(), targetBlock, -1);
                getWorld().breakBlock(targetBlock, true, this);
                progress++;
                targetBlock = null;
                breakTimer = 0;
                searchCooldown = 0;
            }
        }
    }

    // ---------- Охота (еда) ----------
    private void tickHunt() {
        equip(Items.IRON_SWORD);
        pickupItems();

        if (progress >= HUNT_GOAL || isInventoryFull()) {
            finishWork("Вот, добыл еды!");
            return;
        }
        if (targetMob != null && !targetMob.isAlive()) {
            progress++;
            targetMob = null;
            searchCooldown = 20; // постоять и собрать то, что выпало
        }
        if (targetMob == null) {
            if (--searchCooldown > 0) return;
            searchCooldown = 20;
            targetMob = findAnimal();
            stuckTimer = 0;
            if (targetMob == null) {
                if (progress > 0) {
                    finishWork("Больше животных не вижу. Несу что есть.");
                } else {
                    say("Не вижу рядом животных... Пойдём поищем вместе.");
                    setTask(Task.FOLLOW);
                }
                return;
            }
        }
        fight(targetMob);
        if (++stuckTimer > 600) targetMob = null; // не догнал — ищем другого
    }

    // ---------- Сбор урожая ----------
    private void tickHarvest() {
        equip(Items.IRON_HOE);
        pickupItems();

        if (isInventoryFull()) {
            finishWork("Карманы полные! Несу урожай.");
            return;
        }
        if (targetBlock != null && !isMatureCrop(getWorld().getBlockState(targetBlock))) targetBlock = null;
        if (targetBlock == null) {
            if (--searchCooldown > 0) return;
            searchCooldown = 10;
            targetBlock = findCrop();
            stuckTimer = 0;
            if (targetBlock == null) {
                if (progress > 0) {
                    finishWork("Всё собрал и посадил заново! Несу урожай.");
                } else {
                    say("Не вижу спелого урожая рядом.");
                    setTask(Task.FOLLOW);
                }
                return;
            }
        }
        if (workOnBlock(targetBlock, 9.0)) {
            swingHand(Hand.MAIN_HAND);
            BlockState state = getWorld().getBlockState(targetBlock);
            if (state.getBlock() instanceof CropBlock crop) {
                getWorld().breakBlock(targetBlock, true, this);
                getWorld().setBlockState(targetBlock, crop.withAge(0)); // сажаем заново
                progress++;
            }
            targetBlock = null;
            searchCooldown = 5;
        }
    }

    // ---------- Принести вещи хозяину ----------
    private void tickDeliver(PlayerEntity owner) {
        deliverTimer++;
        if (deliverTimer < 30) { // сначала подбираем то, что ещё валяется
            pickupItems();
            getNavigation().stop();
            return;
        }
        if (owner == null) {
            setTask(Task.STAY);
            return;
        }
        if (inventory.isEmpty()) {
            setTask(Task.FOLLOW);
            return;
        }
        double d = squaredDistanceTo(owner);
        if (d > 48 * 48) {
            teleportTo(owner);
        } else if (d > 2.5 * 2.5) {
            if (--repathTimer <= 0) {
                getNavigation().startMovingTo(owner, 1.2);
                repathTimer = 10;
            }
        } else {
            for (int i = 0; i < inventory.size(); i++) {
                ItemStack stack = inventory.removeStack(i);
                if (!stack.isEmpty()) owner.getInventory().offerOrDrop(stack);
            }
            swingHand(Hand.MAIN_HAND);
            say(pick("Держи!", "Вот, это тебе!", "Принёс! Что дальше?"));
            setTask(Task.FOLLOW);
        }
    }

    private void finishWork(String message) {
        say(message);
        if (targetBlock != null) getWorld().setBlockBreakingInfo(getId(), targetBlock, -1);
        Task t = Task.DELIVER;
        setTask(t);
    }

    // ===================== Помощники =====================

    /** Подойти к блоку. Возвращает true, когда блок уже можно ломать. */
    private boolean workOnBlock(BlockPos pos, double reachSq) {
        Vec3d center = Vec3d.ofCenter(pos);
        getLookControl().lookAt(center.x, center.y, center.z);
        if (getEyePos().squaredDistanceTo(center) <= reachSq) {
            getNavigation().stop();
            return true;
        }
        if (--repathTimer <= 0) {
            getNavigation().startMovingTo(center.x, pos.getY(), center.z, 1.0);
            repathTimer = 20;
        }
        if (++stuckTimer > 200) { // не может дойти — пропускаем этот блок
            blacklist.add(pos);
            if (task == Task.GATHER) getWorld().setBlockBreakingInfo(getId(), pos, -1);
            targetBlock = null;
            searchCooldown = 0;
            breakTimer = 0;
        }
        return false;
    }

    private void fight(LivingEntity target) {
        getLookControl().lookAt(target, 30f, 30f);
        double d = squaredDistanceTo(target);
        if (d > 4.0) {
            if (--repathTimer <= 0) {
                getNavigation().startMovingTo(target, 1.2);
                repathTimer = 8;
            }
        } else {
            getNavigation().stop();
        }
        if (d <= 6.0 && attackCooldown <= 0) {
            swingHand(Hand.MAIN_HAND);
            tryAttack(target);
            attackCooldown = 12;
        }
    }

    private BlockPos findBlock() {
        BlockPos origin = getBlockPos();
        for (BlockPos p : BlockPos.iterateOutwards(origin, resource.rangeH, resource.rangeV, resource.rangeH)) {
            if (blacklist.contains(p)) continue;
            if (!resource.matches(getWorld().getBlockState(p))) continue;
            if (resource.needsAir && !touchesAir(p)) continue;
            return p.toImmutable();
        }
        return null;
    }

    private BlockPos findCrop() {
        BlockPos origin = getBlockPos();
        for (BlockPos p : BlockPos.iterateOutwards(origin, 16, 4, 16)) {
            if (blacklist.contains(p)) continue;
            if (isMatureCrop(getWorld().getBlockState(p))) return p.toImmutable();
        }
        return null;
    }

    private static boolean isMatureCrop(BlockState s) {
        return s.getBlock() instanceof CropBlock crop && crop.isMature(s);
    }

    private boolean touchesAir(BlockPos p) {
        for (Direction dir : Direction.values()) {
            if (getWorld().getBlockState(p.offset(dir)).isAir()) return true;
        }
        return false;
    }

    private LivingEntity findMonsterNear(net.minecraft.entity.Entity center, double radius) {
        List<HostileEntity> list = getWorld().getEntitiesByClass(HostileEntity.class,
                center.getBoundingBox().expand(radius),
                e -> e.isAlive() && !(e instanceof EndermanEntity) && !(e instanceof ZombifiedPiglinEntity));
        return list.stream().min(Comparator.comparingDouble(e -> squaredDistanceTo(e))).orElse(null);
    }

    private LivingEntity findAnimal() {
        List<AnimalEntity> list = getWorld().getEntitiesByClass(AnimalEntity.class,
                getBoundingBox().expand(24, 8, 24),
                a -> a.isAlive() && !a.isBaby() && (a instanceof CowEntity || a instanceof PigEntity
                        || a instanceof ChickenEntity || a instanceof SheepEntity || a instanceof RabbitEntity));
        return list.stream().min(Comparator.comparingDouble(a -> squaredDistanceTo(a))).orElse(null);
    }

    private void pickupItems() {
        List<ItemEntity> items = getWorld().getEntitiesByClass(ItemEntity.class,
                getBoundingBox().expand(4, 3, 4), e -> e.isAlive() && !e.getStack().isEmpty());
        for (ItemEntity item : items) {
            ItemStack stack = item.getStack();
            int before = stack.getCount();
            ItemStack rest = inventory.addStack(stack.copy());
            int taken = before - rest.getCount();
            if (taken > 0) sendPickup(item, taken);
            if (rest.isEmpty()) item.discard();
            else item.setStack(rest);
        }
    }

    private boolean isInventoryFull() {
        for (int i = 0; i < inventory.size(); i++) {
            if (inventory.getStack(i).isEmpty()) return false;
        }
        return true;
    }

    private void equip(Item item) {
        if (!getMainHandStack().isOf(item)) equipStack(EquipmentSlot.MAINHAND, new ItemStack(item));
    }

    private void teleportTo(PlayerEntity player) {
        getNavigation().stop();
        requestTeleport(player.getX(), player.getY(), player.getZ());
    }

    private String pick(String... options) {
        return options[getRandom().nextInt(options.length)];
    }

    // ===================== Разговоры =====================

    /** Написать сообщение в чат от имени Друга. */
    public void say(String text) {
        if (getWorld() instanceof ServerWorld sw) {
            Text msg = Text.literal("<")
                    .append(Text.literal(getName().getString()).formatted(Formatting.GREEN))
                    .append("> " + text);
            sw.getServer().getPlayerManager().broadcast(msg, false);
        }
    }

    /** Ответить чуть позже, чтобы ответ появился после сообщения игрока. */
    private void reply(String text, boolean delayed) {
        if (delayed) {
            pendingReply = text;
            replyDelay = 15;
        } else {
            say(text);
        }
    }

    private String statusText() {
        return switch (task) {
            case FOLLOW -> "Иду за тобой и защищаю от монстров.";
            case STAY -> "Стою и жду тебя.";
            case GATHER -> "Добываю " + resource.what + ": " + progress + " из " + resource.goal + ".";
            case HUNT -> "Охочусь: " + progress + " из " + HUNT_GOAL + ".";
            case HARVEST -> "Собираю урожай, уже собрал " + progress + ".";
            case DELIVER -> "Несу тебе вещи!";
        };
    }

    /** Команда из меню (R) или из чата. */
    public void handleCommand(String cmd, PlayerEntity player, boolean delayed) {
        switch (cmd) {
            case "follow" -> { setTask(Task.FOLLOW); reply(pick("Иду за тобой!", "Уже бегу!", "Я рядом!"), delayed); }
            case "stay" -> { setTask(Task.STAY); reply(pick("Хорошо, жду здесь.", "Стою тут.", "Ладно, подожду."), delayed); }
            case "wood" -> startGather(Resource.WOOD, "Пошёл рубить деревья!", delayed);
            case "stone" -> startGather(Resource.STONE, "Пойду накопаю камня!", delayed);
            case "coal" -> startGather(Resource.COAL, "Ищу уголь!", delayed);
            case "iron" -> startGather(Resource.IRON, "Ищу железную руду!", delayed);
            case "food" -> { setTask(Task.HUNT); reply("Пойду поохочусь, принесу еды!", delayed); }
            case "harvest" -> { setTask(Task.HARVEST); reply("Соберу урожай и посажу заново!", delayed); }
            case "give" -> {
                if (inventory.isEmpty()) {
                    reply("У меня ничего нет.", delayed);
                } else {
                    setTask(Task.DELIVER);
                    deliverTimer = 30;
                    reply("Несу вещи!", delayed);
                }
            }
            case "tp" -> { setTask(Task.FOLLOW); teleportTo(player); reply("Я тут!", delayed); }
            case "status" -> reply(statusText(), delayed);
            default -> { }
        }
    }

    private void startGather(Resource r, String message, boolean delayed) {
        setTask(Task.GATHER);
        resource = r;
        reply(message, delayed);
    }

    /** Друг читает сообщение хозяина из чата и решает, что ответить. */
    public void onChat(String raw, ServerPlayerEntity player) {
        claimOwner(player);
        String m = raw.toLowerCase(Locale.ROOT).replace('ё', 'е');
        Set<String> words = new HashSet<>(Arrays.asList(m.split("[^\\p{L}\\p{N}]+")));
        String myName = getName().getString().toLowerCase(Locale.ROOT).replace('ё', 'е');
        boolean calledByName = m.contains(myName);

        // --- Знакомство ---
        if (m.contains("как тебя зовут") || m.contains("кто ты") || m.contains("твое имя")) {
            reply("Я " + getName().getString() + ", твой друг! Могу рубить дерево, копать, охотиться и защищать тебя.", true);
            return;
        }
        int idx = m.indexOf("тебя зовут ");
        if (idx >= 0) {
            String newName = raw.substring(idx + "тебя зовут ".length())
                    .replaceAll("[^\\p{L}\\p{N} _-]", "").trim();
            if (newName.length() > 16) newName = newName.substring(0, 16);
            if (!newName.isEmpty()) {
                setCustomName(Text.literal(newName));
                reply("Отлично! Теперь меня зовут " + newName + "!", true);
                return;
            }
        }

        // --- Просьбы ---
        if (m.contains("дерев") || m.contains("древес") || m.contains("бревн") || m.contains("доск")) {
            handleCommand("wood", player, true); return;
        }
        if (m.contains("уголь") || m.contains("угл")) { handleCommand("coal", player, true); return; }
        if (m.contains("желез")) { handleCommand("iron", player, true); return; }
        if (m.contains("камен") || m.contains("камн") || m.contains("булыжн")) { handleCommand("stone", player, true); return; }
        if (m.contains("урожа") || m.contains("пшениц") || m.contains("морков") || m.contains("картош")
                || m.contains("свекл") || m.contains("ферм")) {
            handleCommand("harvest", player, true); return;
        }
        if (hasAny(words, "еды", "еду", "еда", "поесть", "покушать", "кушать", "жрать", "голоден", "голодный")
                || m.contains("мяс") || m.contains("охот")) {
            handleCommand("food", player, true); return;
        }
        if (m.contains("телепорт") || hasAny(words, "тп")) { handleCommand("tp", player, true); return; }
        if (hasAny(words, "стой", "стоп", "жди", "подожди", "замри", "стоять") || m.contains("останов")) {
            handleCommand("stay", player, true); return;
        }
        if (m.contains("отдай") || m.contains("верни") || m.contains("принеси") || m.contains("дай вещи")
                || m.contains("что у тебя")) {
            handleCommand("give", player, true); return;
        }
        if (m.contains("за мной") || m.contains("ко мне") || hasAny(words, "сюда", "пошли", "пойдем", "идем", "иди", "следуй")) {
            handleCommand("follow", player, true); return;
        }

        // --- Болтовня ---
        if (m.contains("что делаешь") || m.contains("чем занят") || m.contains("что ты делаешь")) {
            handleCommand("status", player, true); return;
        }
        if (m.contains("что умеешь") || m.contains("помощь") || m.contains("команды") || hasAny(words, "help", "помоги")) {
            reply("Я умею: рубить дерево, копать камень, уголь и железо, добывать еду, собирать урожай, "
                    + "ходить за тобой, ждать и отдавать вещи. Пиши мне или нажми R рядом со мной!", true);
            return;
        }
        if (m.contains("как дела") || m.contains("как ты")) {
            reply(pick("Отлично! Готов к приключениям.", "Хорошо! Чем помочь?", "Нормально, только кирка чешется."), true);
            return;
        }
        if (m.contains("спасибо") || hasAny(words, "спс", "пасиб", "благодарю", "thanks")) {
            reply(pick("Всегда пожалуйста!", "Обращайся!", "Для тебя — что угодно!"), true);
            return;
        }
        if (m.contains("молодец") || m.contains("красав") || m.contains("умниц") || m.contains("лучший")) {
            reply(pick("Спасибо, стараюсь!", "Хе-хе, приятно!", "Мы команда!"), true);
            return;
        }
        if (m.contains("привет") || m.contains("здравств") || m.contains("добрый")
                || hasAny(words, "хай", "ку", "hi", "hello", "салют", "здарова")) {
            reply(pick("Привет, " + player.getName().getString() + "!", "Привет! Чем займёмся?", "Здарова, друг!"), true);
            return;
        }
        if (hasAny(words, "пока", "бб", "bye") || m.contains("до свидан")) {
            reply(pick("Пока! Буду ждать.", "До встречи!"), true);
            return;
        }

        // Не понял — отвечаем, только если к нам обратились по имени
        if (calledByName) {
            reply(pick("Не совсем понял... Напиши «что умеешь», и я расскажу.",
                    "Хм? Попробуй сказать «добудь дерево» или «иди за мной»."), true);
        }
    }

    private static boolean hasAny(Set<String> words, String... options) {
        for (String o : options) if (words.contains(o)) return true;
        return false;
    }

    // ===================== Сохранение =====================

    @Override
    public void writeCustomDataToNbt(NbtCompound nbt) {
        super.writeCustomDataToNbt(nbt);
        if (ownerUuid != null) nbt.putUuid("FriendOwner", ownerUuid);
        nbt.put("FriendInventory", inventory.toNbtList(getRegistryManager()));
    }

    @Override
    public void readCustomDataFromNbt(NbtCompound nbt) {
        super.readCustomDataFromNbt(nbt);
        if (nbt.containsUuid("FriendOwner")) ownerUuid = nbt.getUuid("FriendOwner");
        if (nbt.contains("FriendInventory")) {
            inventory.readNbtList(nbt.getList("FriendInventory", NbtElement.COMPOUND_TYPE), getRegistryManager());
        }
    }
}
