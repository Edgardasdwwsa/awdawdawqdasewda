# Key Holder (Fabric, Minecraft 1.21.11)

Press a hotkey and the mod holds a key down **exactly like a real keyboard**: one press, then after the
repeat delay it sends repeat events at the repeat rate - also while a GUI (villager trade screen, inventory...)
is open. That is what makes the Item Scroller "same key does everything" setup work (Use Item + Open/Close
Inventory + villagerTradeFavorites + dropAllMatching all on Tab).

## Use
1. Open settings: **Mod Menu -> Key Holder -> config button**, press `]`, or run `/keyholder gui`.
2. **Key to hold**: default Tab. **Start key**: default K.
3. **Repeat settings**: "Windows keyboard" reads your Control Panel > Keyboard repeat delay/rate automatically.
   Switch to "Custom" to pick your own delay and rate (or `/keyholder rate 3`, `/keyholder delay 500`).
4. Look at a villager and press the start key. Press it again to stop.

Needs Fabric Loader 0.18+ and Fabric API. Mod Menu is optional.

## Build on GitHub
Upload everything (keep `.github`), open the Actions tab, run `build`, download the **keyholder-1.21.11** artifact.
