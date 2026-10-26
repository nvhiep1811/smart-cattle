# Notebook fixtures

`scope_v3_training_guard.py.txt` is the unmodified training-dependencies cell
from the archived private V3 BN-frozen notebook. It is source text, not an
importable module: the regression executes it with controlled manifest and
approval files, without loading Torch or downloading weights. A historical V3
regression must not read the moving production template (currently V5).

`scope_v8_r2_recipe.ipynb` is the archived V8 R2 recipe used as the input for the
V9 EfficientNet notebook builder. It contains no dataset images or weights.
