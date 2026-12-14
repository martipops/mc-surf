plugins {
    id("dev.kikugie.stonecutter")
}

stonecutter active "26.1.2-neoforge"

stonecutter parameters {
    val (_, loader) = current.project.split('-', limit = 2)
    properties {
        tags(current.version, loader)
    }
    // `//? if neoforge {`, `//? if fabric {`
    constants {
        match(loader, "neoforge", "fabric", "forge")
    }
    // Mojang's renames, applied both ways (the source is written with the newer names).
    replacements {
        string(current.parsed >= "1.21.11") {
            replace("ResourceLocation", "Identifier")
        }
        // 26.3's renames, kept by 26.4 (the source is written for 26.1.2). Structural changes are `//? if >=26.3 {` blocks.
        string(current.parsed >= "26.3") {
            replace("InputConstants.Type.KEYSYM", "InputConstants.Type.KEYBOARD")
            replace("PushReaction.BLOCK", "PushReaction.IMMOVEABLE")
            replace("setInvulnerable(true)", "setPermanentlyInvulnerable(true)")
            replace("getMainCamera()", "mainCamera()")
            replace("ps.mulPose(", "ps.rotate(")
            replace("mc.options.hideGui", "mc.gui.hud.isHidden()")
            replace("Commands.LEVEL_GAMEMASTERS", "net.martipops.surf.SurfMod.GAMEMASTERS")
            // The open screen moved from Minecraft to Minecraft.gui.
            replace("mc.screen", "mc.gui.screen()")
            replace("Minecraft.getInstance().screen", "Minecraft.getInstance().gui.screen()")
            replace("mc.setScreen(", "mc.gui.setScreen(")
            replace("minecraft.setScreen(", "minecraft.gui.setScreen(")
            replace("Minecraft.getInstance().setScreen(", "Minecraft.getInstance().gui.setScreen(")
            // Dropping an item for a player says whether the client predicted it (the builder's give-backs: server only).
            replace("p.drop(back, false)", "p.drop(back, false, net.minecraft.util.Prediction.SERVER_ONLY)")
            replace("mc.getMainRenderTarget()", "mc.gameRenderer.mainRenderTarget()")
            // The movement checks moved out of handleMovePlayer (ServerMoveChecksMixin), with the same targets.
            replace("method = \"handleMovePlayer\"", "method = \"handlePlayerPositionChange\"")
        }
        // 26.4's own renames.
        string(current.parsed >= "26.4") {
            // A screen's render no longer gets the mouse and partial tick.
            replace("public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {",
                "public void extractRenderState(GuiGraphicsExtractor g) {")
            replace("super.extractRenderState(g, mouseX, mouseY, a);", "super.extractRenderState(g);")
            replace("public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {",
                "public void extractBackground(GuiGraphicsExtractor g) {")
            // Command arguments must be the game's serializable types; Brigadier's own are refused at registration.
            // The getters (StringArgumentType.getString...) still read the same values.
            replace("StringArgumentType.word(", "net.minecraft.commands.arguments.StringArgument.word(")
            replace("StringArgumentType.string(", "net.minecraft.commands.arguments.StringArgument.string(")
            replace("StringArgumentType.greedyString(", "net.minecraft.commands.arguments.StringArgument.greedyString(")
            replace("IntegerArgumentType.integer(", "net.minecraft.commands.arguments.IntegerArgument.integer(")
            replace("DoubleArgumentType.doubleArg(", "net.minecraft.commands.arguments.DoubleArgument.doubleArg(")
        }
    }
}
