## Pose Play - games module 12 (core 0.11)

New games (module update, no app reinstall needed):
- Super Keeper - block shots with hands, head or knees; co-op goal
- Body Pong - left vs right (or vs the AI) with your hand as the paddle
- Red Light Green Light - run in place, freeze when the guard looks
- Tug of War - pump your arms, teams left vs right or vs the AI
- Math Rush - pop the right answer (maths and missing letters)
- Star Tracer - touch numbered dots to draw shapes
- Beat Punch - rhythm boxing with the drum kit sounds

Build fix: the game-module loader no longer uses a class-loader method that Android does not expose (caused the "Compile" step to fail).
