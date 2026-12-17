# Runs as the player, where they are, after each finish (the function tag #mcsurf:finish).
# Their time is in the score mcsurf.time (milliseconds), their best on that board in mcsurf.best, their rank in
# mcsurf.rank (0: this finish ranks nowhere, as when its board couldn't be saved), and mcsurf.finishes counts their
# finishes.
execute if score @s mcsurf.rank matches 1.. run tellraw @s [{"text":"Example datapack: you finished in "},{"score":{"name":"@s","objective":"mcsurf.time"}},{"text":" ms, rank "},{"score":{"name":"@s","objective":"mcsurf.rank"}}]
execute unless score @s mcsurf.rank matches 1.. run tellraw @s [{"text":"Example datapack: you finished in "},{"score":{"name":"@s","objective":"mcsurf.time"}},{"text":" ms, not ranked"}]
say finished a surf run
