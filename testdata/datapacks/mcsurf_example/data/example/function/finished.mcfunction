# Runs as the player, where they are, after each finish (the function tag #mcsurf:finish).
# Their time is in the score mcsurf.time (milliseconds), their best on that board in mcsurf.best, their rank in
# mcsurf.rank, and mcsurf.finishes counts their finishes.
tellraw @s [{"text":"Example datapack: you finished in "},{"score":{"name":"@s","objective":"mcsurf.time"}},{"text":" ms, rank "},{"score":{"name":"@s","objective":"mcsurf.rank"}}]
say finished a surf run
