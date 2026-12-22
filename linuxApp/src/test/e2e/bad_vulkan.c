/* A Vulkan layer that breaks what the play test asks for, so that Joey64 meets
 * a driver that reports a device and then can't be used:
 *
 *   J64_BAD_VULKAN=device     vkCreateDevice fails
 *   J64_BAD_VULKAN=swapchain  vkCreateSwapchainKHR fails, every time
 *   J64_BAD_VULKAN=crash      the process dies in vkCreateDevice
 *
 * cc -shared -fPIC -o libbad_vulkan.so bad_vulkan.c; play_test.py writes the manifest.
 */
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>
#include <vulkan/vk_layer.h>

#define EXPORT __attribute__((visibility("default")))

static PFN_vkGetInstanceProcAddr next_instance;
static PFN_vkGetDeviceProcAddr next_device;
static VkInstance the_instance;

static int asked_for(const char *what) {
    const char *v = getenv("J64_BAD_VULKAN");
    return v && !strcmp(v, what);
}

static VKAPI_ATTR VkResult VKAPI_CALL create_instance(const VkInstanceCreateInfo *info,
        const VkAllocationCallbacks *alloc, VkInstance *out) {
    VkLayerInstanceCreateInfo *link = (VkLayerInstanceCreateInfo *)info->pNext;
    while (link && !(link->sType == VK_STRUCTURE_TYPE_LOADER_INSTANCE_CREATE_INFO && link->function == VK_LAYER_LINK_INFO))
        link = (VkLayerInstanceCreateInfo *)link->pNext;
    if (!link) return VK_ERROR_INITIALIZATION_FAILED;
    next_instance = link->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    link->u.pLayerInfo = link->u.pLayerInfo->pNext;
    VkResult r = ((PFN_vkCreateInstance)next_instance(NULL, "vkCreateInstance"))(info, alloc, out);
    if (r == VK_SUCCESS) the_instance = *out;
    return r;
}

static VKAPI_ATTR VkResult VKAPI_CALL create_device(VkPhysicalDevice gpu, const VkDeviceCreateInfo *info,
        const VkAllocationCallbacks *alloc, VkDevice *out) {
    if (asked_for("device")) {
        fprintf(stderr, "bad_vulkan: no device\n");
        return VK_ERROR_INITIALIZATION_FAILED;
    }
    if (asked_for("crash")) {
        fprintf(stderr, "bad_vulkan: down it goes\n");
        raise(SIGKILL);
    }
    VkLayerDeviceCreateInfo *link = (VkLayerDeviceCreateInfo *)info->pNext;
    while (link && !(link->sType == VK_STRUCTURE_TYPE_LOADER_DEVICE_CREATE_INFO && link->function == VK_LAYER_LINK_INFO))
        link = (VkLayerDeviceCreateInfo *)link->pNext;
    if (!link) return VK_ERROR_INITIALIZATION_FAILED;
    PFN_vkGetInstanceProcAddr gipa = link->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    next_device = link->u.pLayerInfo->pfnNextGetDeviceProcAddr;
    link->u.pLayerInfo = link->u.pLayerInfo->pNext;
    return ((PFN_vkCreateDevice)gipa(the_instance, "vkCreateDevice"))(gpu, info, alloc, out);
}

static VKAPI_ATTR VkResult VKAPI_CALL create_swapchain(VkDevice device, const VkSwapchainCreateInfoKHR *info,
        const VkAllocationCallbacks *alloc, VkSwapchainKHR *out) {
    if (asked_for("swapchain")) return VK_ERROR_INITIALIZATION_FAILED;
    return ((PFN_vkCreateSwapchainKHR)next_device(device, "vkCreateSwapchainKHR"))(device, info, alloc, out);
}

static PFN_vkVoidFunction VKAPI_CALL get_device(VkDevice device, const char *name);
static PFN_vkVoidFunction VKAPI_CALL get_instance(VkInstance instance, const char *name);

static PFN_vkVoidFunction ours(const char *name) {
    if (!strcmp(name, "vkGetInstanceProcAddr")) return (PFN_vkVoidFunction)get_instance;
    if (!strcmp(name, "vkGetDeviceProcAddr")) return (PFN_vkVoidFunction)get_device;
    if (!strcmp(name, "vkCreateInstance")) return (PFN_vkVoidFunction)create_instance;
    if (!strcmp(name, "vkCreateDevice")) return (PFN_vkVoidFunction)create_device;
    if (!strcmp(name, "vkCreateSwapchainKHR")) return (PFN_vkVoidFunction)create_swapchain;
    return NULL;
}

static PFN_vkVoidFunction VKAPI_CALL get_device(VkDevice device, const char *name) {
    PFN_vkVoidFunction f = ours(name);
    return f ? f : next_device(device, name);
}

static PFN_vkVoidFunction VKAPI_CALL get_instance(VkInstance instance, const char *name) {
    PFN_vkVoidFunction f = ours(name);
    return f ? f : next_instance ? next_instance(instance, name) : NULL;
}

EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkNegotiateLoaderLayerInterfaceVersion(VkNegotiateLayerInterface *v) {
    if (v->loaderLayerInterfaceVersion > 2) v->loaderLayerInterfaceVersion = 2;
    v->pfnGetInstanceProcAddr = get_instance;
    v->pfnGetDeviceProcAddr = get_device;
    v->pfnGetPhysicalDeviceProcAddr = NULL;
    return VK_SUCCESS;
}
