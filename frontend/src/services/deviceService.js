import api from "./api.js";

// Register current device
export const registerDevice = async (device) => {
  return api.post("/device/register", device);
};

// Get all registered devices
export const getDevices = async () => {
  return api.get("/device/list");
};

