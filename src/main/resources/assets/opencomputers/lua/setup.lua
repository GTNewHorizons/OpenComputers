-- Runs once for every new Lua state, before any other script. Saved computers
-- refer to global functions by name, so they pick up the functions from here
-- when they are loaded.

local collectgarbage, error, pairs, setmetatable, tonumber, type =
  collectgarbage, error, pairs, setmetatable, tonumber, type
local getinfo, getmetatable = debug.getinfo, debug.getmetatable
local find, gsub, running = string.find, string.gsub, coroutine.running

-- Only supports the options with results that are available to programs.
function debug.getinfo(...)
  local thread, f, what
  if type((...)) == "thread" then
    thread, f, what = ...
  else
    f, what = ...
  end
  if what == nil then
    what = "Slntu"
  elseif type(what) ~= "string" then
    error("bad argument to 'getinfo' (invalid option)", 2)
  end
  what = gsub(what, "[fL]", "")
  if find(what, "[^Slnrtu]") then
    error("bad argument to 'getinfo' (invalid option)", 2)
  end
  local result
  if thread and thread ~= running() then
    result = getinfo(thread, f, what)
  else
    f = type(f) == "string" and tonumber(f) or f
    if type(f) == "number" and f >= 1 then
      f = f + 1 -- skip this function
    end
    result = getinfo(f, what)
  end
  return result
end

-- Tables that got another metatable and their new metatables. They are kept
-- until the garbage collector has finished its current cycle, which is when
-- the entry in the weak table goes away.
local replaced, replacedCount = {}, 0
local currentCycle = setmetatable({}, {__mode="v"})

_G.setmetatable = function(t, mt)
  -- Has to stay in a local variable until the metatable is set.
  local cycle
  if type(t) == "table" and (getmetatable(t) ~= nil or replaced[t]) then
    cycle = currentCycle[1]
    if cycle ~= nil and replacedCount >= 100 then
      cycle = nil
      collectgarbage()
      cycle = currentCycle[1]
    end
    if cycle == nil then
      replaced, replacedCount = {}, 0
      cycle = {}
      currentCycle[1] = cycle
    end
    for _, kept in pairs({t, mt}) do
      if type(kept) == "table" and not replaced[kept] then
        replaced[kept] = true
        replacedCount = replacedCount + 1
      end
    end
  end
  setmetatable(t, mt)
  return t
end
