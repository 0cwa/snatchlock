-- Independently authored experimental heuristic, not validated for protection.
-- Window maximum acceleration magnitudes are measured in m/s².
slug = "snatchlock-baseline"
name = "Experimental baseline"
params = {}

function evaluate(f, p)
  return f["PRE.max"] < 15 and f["POST.max"] > 35
end
