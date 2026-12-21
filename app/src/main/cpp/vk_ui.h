#pragma once
// The UI layer and panel-rotation turn pass on Vulkan (design 03 sections 4
// and 6): a persistent R8G8B8A8_UNORM sampled image holding the layer, one
// persistently mapped staging buffer per sync frame (a copy never overwrites
// a buffer an earlier frame is still reading), dirty-band copies, and one
// full-screen triangle with premultiplied blending over the swapchain (or
// turn) image in a LOAD_OP_LOAD render pass. The same pipeline draws the
// turn image rotated onto the swapchain when preTransform cannot.
// Compiled on both platforms; never prepared on Android (the layer is never
// configured there and the panel is never rotated for us).
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include <functional>

class VkUi {
public:
    static constexpr uint32_t kFrames = 3; // VkContext's frames in flight

    void setDevice(VkDevice device, const VkPhysicalDeviceMemoryProperties& mem,
                   PFN_vkGetDeviceProcAddr gdpa, std::function<void()> idle);

    // The render pass for a target format (swapchain or turn image), made on
    // first use and remade when the format changes. VK_NULL_HANDLE on failure.
    VkRenderPass renderPass(VkFormat format);

    // Record the UI layer over [fb] (extent = the framebuffer's size, logical
    // geometry): uploads the dirty bands and draws one blended triangle.
    // The caller barriers the target to COLOR_ATTACHMENT_OPTIMAL before and
    // away after. False when the layer is invisible/unconfigured or the pass
    // cannot run here; the caller then presents without it.
    bool recordUi(VkCommandBuffer cmd, uint32_t frame, VkFramebuffer fb, VkExtent2D extent,
                  VkFormat format);

    // Record [srcView] (the logical turn image) rotated [rotation] degrees
    // onto [fb] (panel geometry), opaque. Same barrier contract as recordUi.
    bool recordTurn(VkCommandBuffer cmd, uint32_t frame, VkFramebuffer fb, VkExtent2D extent,
                    VkFormat format, VkImageView srcView, int rotation);

    void destroy();

private:
    struct Img {
        VkImage image = VK_NULL_HANDLE;
        VkDeviceMemory mem = VK_NULL_HANDLE;
        VkImageView view = VK_NULL_HANDLE;
    };
    bool ensurePipeline(VkFormat format);
    bool ensureImage(int w, int h);
    bool makeImage(uint32_t w, uint32_t h, VkImageUsageFlags usage, Img& img);
    void freeImage(Img& img);
    void draw(VkCommandBuffer cmd, uint32_t frame, int setIndex, VkFramebuffer fb,
              VkExtent2D extent, VkImageView srcView, bool linear, int turn, bool flipY,
              bool blend);

    VkDevice device_ = VK_NULL_HANDLE;
    VkPhysicalDeviceMemoryProperties mem_{};
    std::function<void()> idle_;
    bool failed_ = false;

    VkSampler samplerNear_ = VK_NULL_HANDLE, samplerLinear_ = VK_NULL_HANDLE;
    VkDescriptorSetLayout setLayout_ = VK_NULL_HANDLE;
    VkPipelineLayout layout_ = VK_NULL_HANDLE;
    VkDescriptorPool pool_ = VK_NULL_HANDLE;
    // Two sets per frame: the UI draw and the turn draw can be in one submission,
    // and a set must not be updated between draws that reference it.
    VkDescriptorSet sets_[2][kFrames] = {};
    VkShaderModule vert_ = VK_NULL_HANDLE, frag_ = VK_NULL_HANDLE;
    VkRenderPass pass_ = VK_NULL_HANDLE;
    VkPipeline pipe_ = VK_NULL_HANDLE;
    VkFormat format_ = VK_FORMAT_UNDEFINED;

    Img image_;
    int imageW_ = 0, imageH_ = 0;
    bool imageReady_ = false; // in SHADER_READ_ONLY_OPTIMAL with content
    VkBuffer staging_[kFrames] = {};
    VkDeviceMemory stagingMem_[kFrames] = {};
    void* stagingMap_[kFrames] = {};
    size_t stagingSize_ = 0;

#define VKUI_FUNCS(X) X(vkCreateSampler) X(vkDestroySampler) X(vkCreateDescriptorSetLayout) \
    X(vkDestroyDescriptorSetLayout) X(vkCreatePipelineLayout) X(vkDestroyPipelineLayout) \
    X(vkCreateDescriptorPool) X(vkDestroyDescriptorPool) X(vkAllocateDescriptorSets) \
    X(vkUpdateDescriptorSets) X(vkCreateShaderModule) X(vkDestroyShaderModule) \
    X(vkCreateRenderPass) X(vkDestroyRenderPass) X(vkCreateGraphicsPipelines) X(vkDestroyPipeline) \
    X(vkCreateImage) X(vkDestroyImage) X(vkGetImageMemoryRequirements) X(vkAllocateMemory) \
    X(vkFreeMemory) X(vkBindImageMemory) X(vkCreateImageView) X(vkDestroyImageView) \
    X(vkCreateBuffer) X(vkDestroyBuffer) X(vkGetBufferMemoryRequirements) X(vkBindBufferMemory) \
    X(vkMapMemory) X(vkUnmapMemory) X(vkCmdCopyBufferToImage) X(vkCmdPipelineBarrier) \
    X(vkCmdBeginRenderPass) X(vkCmdEndRenderPass) X(vkCmdBindPipeline) X(vkCmdBindDescriptorSets) \
    X(vkCmdPushConstants) X(vkCmdDraw) X(vkCmdSetViewport) X(vkCmdSetScissor)
#define VKUI_MEMBER(name) PFN_##name name = nullptr;
    VKUI_FUNCS(VKUI_MEMBER)
#undef VKUI_MEMBER
};
