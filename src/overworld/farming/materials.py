"""Which mobs drop which material, in all four grades (LF, MF, HF and FF).

From the drop previews in the game's data (version 4.0), and Game8 for the R8-DIO in Warborn Core.
Flora Drone drops Exoswarm Core too, but ``world.txt`` has no places for it.
"""

MATERIALS = {
    "Artificial Core": (
        "Deep Digger", "Mirabelle MBD-01", "Mirabelle MBD-01: Fractured", "R8-DIO LDR600",
        "R8-DIO LDR600: Fractured",
    ),
    "Autopuppet Kernel": (
        "Fog Lionarch", "Fog Lionarch: Body", "Fog Lionarch: Head", "Formrender", "Skywatch Lancer",
    ),
    "Crude Ring / Tailored Ring": (
        "Exile", "Exile Leader", "Exile Technician",
    ),
    "Exoswarm Core": (
        "Flora Reindeer", "Glommoth", "Ironhoof", "Kronablight", "Mining Drone", "Mining Reindeer",
        "Sabercat Prowler", "Sabercat Reaver", "Voidwing Moth",
    ),
    "Exoswarm Pendant": (
        "Kronaclaw", "Outcast Executioner", "Thundstaff Outcast",
    ),
    "Howler Core": (
        "Abysscrest Gladiator", "Baby Roseshroom", "Baby Viridblaze Saurian", "Chirpuff", "Cruisewing",
        "Cyan-Feathered Heron", "Diamondclaw", "Dwarf Cassowary", "Excarat", "Flamecrest Gladiator",
        "Frostcrest Gladiator", "Frostscourge Stalker", "Fusion Dreadmane", "Galecrest Gladiator",
        "Galescourge Stalker", "Glacio Dreadmane", "Gulpuff", "Havoc Dreadmane", "Hoartoise", "Hoochief Cyclone",
        "Hoochief Menace", "Hooscamp Clapperclaw", "Hooscamp Flinger", "Hurriclaw", "Lava Larva",
        "Lightcrest Gladiator", "Lightcrusher", "Roseshroom", "Sabyr Boar", "Spearback", "Thundercrest Gladiator",
        "Violet-Feathered Heron", "Viridblaze Saurian", "Voltscourge Stalker",
    ),
    "Mask of Constraint / Mask of Insanity": (
        "Abyssal Gunmaster", "Fractsidus Cannoneer", "Fractsidus Executioner", "Fractsidus Gunmaster",
        "Fractsidus Inspector", "Fractsidus Thruster",
    ),
    "Mech Core": (
        "Geospider S4", "Spacetrek Explorer", "Twin Nova: Collapsar Blade", "Twin Nova: Nebulous Cannon",
    ),
    "Polygon Core": (
        "Abysscrest Gladiator", "Aero Prism", "Autopuppet Scout", "Calcified Junrock", "Carapace", "Chest Mimic",
        "Chop Chop", "Chop Chop: Headless", "Chop Chop: Leftless", "Chop Chop: Rightless", "Cuddle Wuddle",
        "Diggy Duggy", "Fission Junrock", "Flamecrest Gladiator", "Frostcrest Gladiator", "Fusion Prism",
        "Glacio Prism", "Golden Junrock", "Havoc Prism", "Hocus Pocus", "Lightcrest Gladiator", "Lottie Lost",
        "Lumiscale Construct", "Rage Against the Statue", "Spectro Prism", "Stonewall Bracer",
        "Traffic Illuminator", "Vanguard Junrock",
    ),
    "Storm Core": (
        "Outlaw", "Spiny Saucer",
    ),
    "Tidal Residuum": (
        "Abyssal Gladius", "Abyssal Mercator", "Abyssal Patricius", "Abysscrest Gladiator", "Aero Drake",
        "Capitaneus", "Corrosaurus", "Devotee's Flesh", "Diurnus Knight", "Electro Drake", "Fae Ignis",
        "Flamecrest Gladiator", "Frostcrest Gladiator", "Fusion Drake", "Glacio Drake", "Havoc Drake", "Kerasaur",
        "La Guardia", "Nimbus Wraith", "Nocturnus Knight", "Pilgrim's Shell", "Questless Knight", "Sacerdos",
        "Sagittario", "Spectro Drake", "Thundercrest Gladiator", "Vitreum Dancer",
    ),
    "Warborn Core": (
        "Boomie Zoomie", "Boomie Zoomie: Fractured", "Ibar V2: Blast", "Ibar V2: Laser", "Iron Roar",
        "Iron Roar: Fractured", "R8-DIO LDR600", "R8-DIO LDR600: Fractured", "Scavenging Miner",
        "Scavenging Miner: Fractured", "Wreck Shark", "Wreck Shark: Blast", "Wreck Shark: Swift", "Wreckborn Siren",
        "Wreckborn Siren: Fractured",
    ),
    "Whisperin Core": (
        "Abysscrest Gladiator", "Aero Predator", "Chasm Guardian", "Clang Bang", "Electro Predator", "Flautist",
        "Frostbite Coleoid", "Fusion Warrior", "Galecrest Gladiator", "Glacio Predator", "Havoc Warrior",
        "Iceglint Dancer", "Lightcrest Gladiator", "Rocksteady Guardian", "Shadow Stepper", "Smiter", "Smolder",
        "Snip Snap", "Tambourinist", "Thundercrest Gladiator", "Tick Tack", "Whiff Whaff", "Windlash Coleoid",
        "Zig Zag", "Zip Zap",
    ),
}
