# dittoCAD tenets (*RFC 2119*)

## How dittoCAD works

- **Composition.** A model is built from elements that **MUST** combine, nest and come apart again. A composite **MUST** act as one thing in every respect, and splitting it **MUST NOT** lose what it was made of.
- **Current state, hierarchy, not history.** The hierarchy **MUST** list things that *exist*, never things that *happened*. There is no timeline. Evaluation order **MUST** come from dependencies, so you edit the model as it is now. **PRIORITY** **MAY** resolve genuine ambiguity, and nothing else.
- **Non-destructive.** Every action **MUST** be defined by parameters and links, and stay editable. Nothing **NEEDS** to be baked or flattened. Cuts, extensions and deletes **MUST** stay visible in the hierarchy. A user **MAY** bake anything if they're feeling crazy, and that is always their choice, never ours.
- **Iteration.** You **MUST** be able to change anything at any time, and everything that depends on it follows. Links **MUST** persist while they make sense. A link breaks only when it no longer makes sense, only with the user's confirmation, and only the part that has to break.
- **Visual and code, one model.** The same element **MUST** be drivable by direct manipulation and by code at once. Neither **MAY** silently overwrite, flatten or duplicate the other.
- **Intuitive by default, fast for experts.** Tools **MUST** appear where you are working, on what you selected. The same thing **MUST** look and behave the same everywhere. There **MUST NOT** be selection-order rituals or workspace silos.
- **Customizable.** We don't force the user to dig holes with spoons. Every keybinding **MUST** be rebindable, every command **MUST** be reachable from search, and anything a user does repeatedly **SHOULD** be something they can make faster their own way.
- **Instant.** A basic action **MUST NOT** make you wait. Slowness is a bug, never a trade-off we hide. Performance optimizations **SHOULD NOT** ever impact UX: no visible shortcuts, stale results or degraded interaction in exchange for speed.
- **Failures explain themselves.** When an action can't be done, the app **MUST** leave your model as it was, highlight the faces, edges or constraints involved in the viewport, and tell you in plain words what failed, which input caused it and what you can change to fix it. If the cause isn't known, it **MUST** say that instead of inventing one. It **MUST NOT** fail silently or produce broken geometry. Failures **MUST NEVER** be our fault, and we **NEVER** blame the user, only help them or get out of their way.  
- **Yours.** Your models, formats and data **MUST** stay yours. No lock-in.

## Why?

Professional CAD is outdated, **ineffective and unintuitive**, and it  **performs *abysmally*.** 
\
That includes Offshape™. Confusion365™ barely improves on SeldomWorks™, and its timeline is a failure of both UX and tech: it will ***always*** be **slow**, and it punishes **iterative** work. Do a subtractive extrusion and the cutting volume can never fully be treated the same again, without "going back in time" and hoping your changes don't render a face unrecognizable to a timeline engine that is somehow simultaneously oversimplistic and **bloated**, and that is the *best* case: a tracked feature. Missing data from **destructive actions** is a big part of why going from CAD to CAM is so painful and it just doesn't need to be so hard. Fillets like to break when you touch a neighbouring face **without a good or valid explanation.** Selecting something often leaves you with **zero tools or information in the viewport**, and ***"1x FACE / AREA: 1234mmHAT2"*** in tiny text in the bottom right. **Consistency** across terminology, controls and information is just terrible everywhere.




The business model of all of these companies is predatory and unethical (*and should probably just be illegal?*). The free alternatives are just not good enough to count as real alternatives, and the reasonably priced alternatives just don't exist. \
We are here to *improve everything* and replace [lazy, bloated, greedy](https://i.pinimg.com/originals/b6/03/87/b60387ca59bbe2c1f6681cfe6cdfb25f.gif) corporations camping the space collecting their unearned lordly tax while delivering absolutely f***all.\
![lazy, bloated, greedy](https://i.pinimg.com/originals/b6/03/87/b60387ca59bbe2c1f6681cfe6cdfb25f.gif)

We are trying something a bit new, but we are intensely focused on current and historical CAD community feedback, highly invested in intuitive UX, and, though we aim to make the software refreshingly pleasant for experienced CAD users, we don't cater to old CAD e*mac*s-esque zealotry.\
We aim to lower the skill floor drastically by pure means of improved UX, without lowering the ceiling, all on our own kernel.

Shout out to [SolidCraft](https://github.com/tangency-labs/solidcraft); that's [pretty neat](https://c.tenor.com/KKZKDez5wj8AAAAC/tenor.gif). We're on a different mission, though.

***The Parasordid and ACHES geometric modeling kernels are hereby DEAD to me.***

(Names are for illustrative purposes and don't necessarily point the finger at specific companies or software.)




