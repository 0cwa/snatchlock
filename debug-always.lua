-- Debugging model: accepts every trigger that reaches evaluation.
-- NOTE: a model cannot bypass the pipeline gates - the peak gate (~3g),
-- scan window and the ~3s evaluation delay still apply. If the phone
-- still does not lock with this model selected, the problem is in the
-- service/pipeline path, not in model logic.

slug = "debug-always"
name = "Debug: always lock"

function evaluate(f, p)
    return true
end
