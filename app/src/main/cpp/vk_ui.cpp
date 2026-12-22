#include "vk_ui.h"
#include "joeylog.h"
#include "ui_layer.h"
#include "shaders/ui_spv.h"

#include <algorithm>
#include <cstring>
#include <vector>

#define LOGI(...) joeyLog(ANDROID_LOG_INFO, "joey64host", __VA_ARGS__)
#define LOGE(...) joeyLog(ANDROID_LOG_ERROR, "joey64host", __VA_ARGS__)

namespace {
const VkImageSubresourceRange kWhole{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};

void barrier(PFN_vkCmdPipelineBarrier fn, VkCommandBuffer cmd, VkImage img, VkImageLayout from,
             VkImageLayout to, VkAccessFlags srcA, VkAccessFlags dstA, VkPipelineStageFlags srcS,
             VkPipelineStageFlags dstS) {
    VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    b.oldLayout = from; b.newLayout = to; b.srcAccessMask = srcA; b.dstAccessMask = dstA;
    b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = img; b.subresourceRange = kWhole;
    fn(cmd, srcS, dstS, 0, 0, nullptr, 0, nullptr, 1, &b);
}
} // namespace

void VkUi::setDevice(VkDevice device, const VkPhysicalDeviceMemoryProperties& mem,
                     PFN_vkGetDeviceProcAddr gdpa, std::function<void()> idle) {
    device_ = device; mem_ = mem; idle_ = std::move(idle);
#define VKUI_LOAD(name) name = reinterpret_cast<PFN_##name>(gdpa(device, #name));
    VKUI_FUNCS(VKUI_LOAD)
#undef VKUI_LOAD
}

VkRenderPass VkUi::renderPass(VkFormat format) {
    return ensurePipeline(format) ? pass_ : VK_NULL_HANDLE;
}

bool VkUi::ensurePipeline(VkFormat format) {
    if (pipe_ && format == format_) return true;
    if (!device_) return false;
    if (pipe_ && idle_) idle_(); // format changed: earlier frames may use the old pass
    if (pipe_) { vkDestroyPipeline(device_, pipe_, nullptr); pipe_ = VK_NULL_HANDLE; }
    if (pass_) { vkDestroyRenderPass(device_, pass_, nullptr); pass_ = VK_NULL_HANDLE; }
    // Retryable: each object is guarded on its own, so a transient failure
    // (or a format change after one) does not latch the pass off forever.
    if (!samplerNear_ || !samplerLinear_) {
        for (auto [sampler, filter] : {std::pair{&samplerNear_, VK_FILTER_NEAREST},
                                       std::pair{&samplerLinear_, VK_FILTER_LINEAR}}) {
            if (*sampler) continue;
            VkSamplerCreateInfo si{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
            si.magFilter = si.minFilter = filter;
            si.mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST;
            si.addressModeU = si.addressModeV = si.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
            if (vkCreateSampler(device_, &si, nullptr, sampler) != VK_SUCCESS) return false;
        }
    }
    if (!setLayout_) {
        VkDescriptorSetLayoutBinding b{};
        b.binding = 0; b.descriptorCount = 1;
        b.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        b.stageFlags = VK_SHADER_STAGE_FRAGMENT_BIT;
        VkDescriptorSetLayoutCreateInfo dli{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
        dli.bindingCount = 1; dli.pBindings = &b;
        if (vkCreateDescriptorSetLayout(device_, &dli, nullptr, &setLayout_) != VK_SUCCESS)
            return false;
    }
    if (!layout_) {
        VkPushConstantRange pr{VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, 12};
        VkPipelineLayoutCreateInfo pli{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
        pli.setLayoutCount = 1; pli.pSetLayouts = &setLayout_;
        pli.pushConstantRangeCount = 1; pli.pPushConstantRanges = &pr;
        if (vkCreatePipelineLayout(device_, &pli, nullptr, &layout_) != VK_SUCCESS) return false;
    }
    if (!pool_) {
        VkDescriptorPoolSize size{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 2 * kFrames};
        VkDescriptorPoolCreateInfo dpi{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
        dpi.maxSets = 2 * kFrames; dpi.poolSizeCount = 1; dpi.pPoolSizes = &size;
        if (vkCreateDescriptorPool(device_, &dpi, nullptr, &pool_) != VK_SUCCESS) return false;
        VkDescriptorSetLayout layouts[2 * kFrames];
        std::fill(layouts, layouts + 2 * kFrames, setLayout_);
        VkDescriptorSetAllocateInfo dai{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
        dai.descriptorPool = pool_; dai.descriptorSetCount = 2 * kFrames;
        dai.pSetLayouts = layouts;
        if (vkAllocateDescriptorSets(device_, &dai, &sets_[0][0]) != VK_SUCCESS) {
            vkDestroyDescriptorPool(device_, pool_, nullptr);
            pool_ = VK_NULL_HANDLE;
            return false;
        }
    }
    if (!vert_) {
        VkShaderModuleCreateInfo vmi{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        vmi.codeSize = sizeof(k_ui_vert_spv); vmi.pCode = k_ui_vert_spv;
        if (vkCreateShaderModule(device_, &vmi, nullptr, &vert_) != VK_SUCCESS) return false;
    }
    if (!frag_) {
        VkShaderModuleCreateInfo fmi{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        fmi.codeSize = sizeof(k_ui_frag_spv); fmi.pCode = k_ui_frag_spv;
        if (vkCreateShaderModule(device_, &fmi, nullptr, &frag_) != VK_SUCCESS) return false;
    }

    VkAttachmentDescription att{};
    att.format = format;
    att.samples = VK_SAMPLE_COUNT_1_BIT;
    att.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD; // over the game picture already there
    att.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    att.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    att.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    att.initialLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
    att.finalLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
    VkAttachmentReference ref{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription sub{};
    sub.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    sub.colorAttachmentCount = 1;
    sub.pColorAttachments = &ref;
    VkSubpassDependency dep{};
    dep.srcSubpass = VK_SUBPASS_EXTERNAL; dep.dstSubpass = 0;
    dep.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dep.dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dep.srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    dep.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    VkRenderPassCreateInfo rpi{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    rpi.attachmentCount = 1; rpi.pAttachments = &att;
    rpi.subpassCount = 1; rpi.pSubpasses = &sub;
    rpi.dependencyCount = 1; rpi.pDependencies = &dep;
    if (vkCreateRenderPass(device_, &rpi, nullptr, &pass_) != VK_SUCCESS) return false;

    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[0].stage = VK_SHADER_STAGE_VERTEX_BIT; stages[0].module = vert_; stages[0].pName = "main";
    stages[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT; stages[1].module = frag_; stages[1].pName = "main";
    VkPipelineVertexInputStateCreateInfo vi{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    VkPipelineInputAssemblyStateCreateInfo ia{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
    ia.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
    VkPipelineViewportStateCreateInfo vp{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
    vp.viewportCount = 1; vp.scissorCount = 1;
    VkPipelineRasterizationStateCreateInfo rs{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
    rs.polygonMode = VK_POLYGON_MODE_FILL;
    rs.cullMode = VK_CULL_MODE_NONE;
    rs.frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE;
    rs.lineWidth = 1.0f;
    VkPipelineMultisampleStateCreateInfo ms{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
    ms.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
    VkPipelineDepthStencilStateCreateInfo ds{VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO};
    VkPipelineColorBlendAttachmentState blend{};
    blend.blendEnable = VK_TRUE;
    blend.srcColorBlendFactor = VK_BLEND_FACTOR_ONE; // premultiplied
    blend.dstColorBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
    blend.colorBlendOp = VK_BLEND_OP_ADD;
    blend.srcAlphaBlendFactor = VK_BLEND_FACTOR_ONE;
    blend.dstAlphaBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
    blend.alphaBlendOp = VK_BLEND_OP_ADD;
    blend.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT |
                           VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT;
    VkPipelineColorBlendStateCreateInfo cb{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
    cb.attachmentCount = 1; cb.pAttachments = &blend;
    VkDynamicState dyn[] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo dy{VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO};
    dy.dynamicStateCount = 2; dy.pDynamicStates = dyn;
    VkGraphicsPipelineCreateInfo ci{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
    ci.stageCount = 2; ci.pStages = stages;
    ci.pVertexInputState = &vi;
    ci.pInputAssemblyState = &ia;
    ci.pViewportState = &vp;
    ci.pRasterizationState = &rs;
    ci.pMultisampleState = &ms;
    ci.pDepthStencilState = &ds;
    ci.pColorBlendState = &cb;
    ci.pDynamicState = &dy;
    ci.layout = layout_;
    ci.renderPass = pass_;
    ci.subpass = 0;
    if (vkCreateGraphicsPipelines(device_, VK_NULL_HANDLE, 1, &ci, nullptr, &pipe_) != VK_SUCCESS) {
        LOGE("vulkan: ui pass pipeline failed");
        pipe_ = VK_NULL_HANDLE;
        return false;
    }
    format_ = format;
    LOGI("vulkan: ui layer pass ready (format %d)", (int)format);
    return true;
}

bool VkUi::makeImage(uint32_t w, uint32_t h, VkImageUsageFlags usage, Img& img) {
    VkImageCreateInfo ci{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    ci.imageType = VK_IMAGE_TYPE_2D; ci.format = VK_FORMAT_R8G8B8A8_UNORM;
    ci.extent = {w, h, 1}; ci.mipLevels = 1; ci.arrayLayers = 1;
    ci.samples = VK_SAMPLE_COUNT_1_BIT; ci.tiling = VK_IMAGE_TILING_OPTIMAL;
    ci.usage = usage; ci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    ci.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    if (vkCreateImage(device_, &ci, nullptr, &img.image) != VK_SUCCESS) {
        img.image = VK_NULL_HANDLE;
        return false;
    }
    VkMemoryRequirements req;
    vkGetImageMemoryRequirements(device_, img.image, &req);
    uint32_t type = UINT32_MAX;
    for (uint32_t t = 0; t < mem_.memoryTypeCount && type == UINT32_MAX; t++)
        if ((req.memoryTypeBits & (1u << t)) &&
            (mem_.memoryTypes[t].propertyFlags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT)) type = t;
    if (type == UINT32_MAX) // lavapipe and friends: any type the image accepts
        for (uint32_t t = 0; t < mem_.memoryTypeCount && type == UINT32_MAX; t++)
            if (req.memoryTypeBits & (1u << t)) type = t;
    VkMemoryAllocateInfo mai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    mai.allocationSize = req.size; mai.memoryTypeIndex = type;
    if (type == UINT32_MAX || vkAllocateMemory(device_, &mai, nullptr, &img.mem) != VK_SUCCESS) {
        img.mem = VK_NULL_HANDLE;
        freeImage(img);
        return false;
    }
    vkBindImageMemory(device_, img.image, img.mem, 0);
    VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    vi.image = img.image; vi.viewType = VK_IMAGE_VIEW_TYPE_2D;
    vi.format = ci.format; vi.subresourceRange = kWhole;
    if (vkCreateImageView(device_, &vi, nullptr, &img.view) != VK_SUCCESS) {
        img.view = VK_NULL_HANDLE;
        freeImage(img);
        return false;
    }
    return true;
}

void VkUi::freeImage(Img& img) {
    if (img.view) vkDestroyImageView(device_, img.view, nullptr);
    if (img.image) vkDestroyImage(device_, img.image, nullptr);
    if (img.mem) vkFreeMemory(device_, img.mem, nullptr);
    img = Img{};
}

bool VkUi::ensureImage(int w, int h) {
    if (image_.image && w == imageW_ && h == imageH_) return true;
    if (image_.image && idle_) idle_(); // earlier frames may still sample it
    freeImage(image_);
    imageW_ = imageH_ = 0;
    imageReady_ = false;
    if (!makeImage((uint32_t)w, (uint32_t)h,
                   VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT, image_)) {
        LOGE("vulkan: ui layer image %dx%d failed", w, h);
        freeImage(image_);
        return false;
    }
    // One persistently mapped staging buffer per sync frame.
    size_t bytes = (size_t)w * h * 4;
    if (bytes != stagingSize_) {
        for (uint32_t i = 0; i < kFrames; i++) {
            if (stagingMap_[i]) { vkUnmapMemory(device_, stagingMem_[i]); stagingMap_[i] = nullptr; }
            if (staging_[i]) { vkDestroyBuffer(device_, staging_[i], nullptr); staging_[i] = VK_NULL_HANDLE; }
            if (stagingMem_[i]) { vkFreeMemory(device_, stagingMem_[i], nullptr); stagingMem_[i] = VK_NULL_HANDLE; }
        }
        stagingSize_ = 0;
        for (uint32_t i = 0; i < kFrames; i++) {
            VkBufferCreateInfo bi{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
            bi.size = bytes; bi.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
            bi.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
            if (vkCreateBuffer(device_, &bi, nullptr, &staging_[i]) != VK_SUCCESS) {
                freeImage(image_);
                return false;
            }
            VkMemoryRequirements req;
            vkGetBufferMemoryRequirements(device_, staging_[i], &req);
            uint32_t type = UINT32_MAX;
            const VkMemoryPropertyFlags want =
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
            for (uint32_t t = 0; t < mem_.memoryTypeCount && type == UINT32_MAX; t++)
                if ((req.memoryTypeBits & (1u << t)) &&
                    (mem_.memoryTypes[t].propertyFlags & want) == want) type = t;
            VkMemoryAllocateInfo mai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
            mai.allocationSize = req.size; mai.memoryTypeIndex = type;
            if (type == UINT32_MAX ||
                vkAllocateMemory(device_, &mai, nullptr, &stagingMem_[i]) != VK_SUCCESS ||
                vkBindBufferMemory(device_, staging_[i], stagingMem_[i], 0) != VK_SUCCESS ||
                vkMapMemory(device_, stagingMem_[i], 0, VK_WHOLE_SIZE, 0, &stagingMap_[i]) != VK_SUCCESS) {
                LOGE("vulkan: ui layer staging %dx%d failed", w, h);
                freeImage(image_); // imageW_ stays 0: the next present retries both
                return false;
            }
        }
        stagingSize_ = bytes;
    }
    imageW_ = w; imageH_ = h;
    LOGI("vulkan: ui layer %dx%d", w, h);
    return true;
}

void VkUi::draw(VkCommandBuffer cmd, uint32_t frame, int setIndex, VkFramebuffer fb,
                VkExtent2D extent, VkImageView srcView, bool linear, int turn, bool flipY,
                bool blend) {
    VkDescriptorImageInfo info{linear ? samplerLinear_ : samplerNear_, srcView,
                               VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
    VkWriteDescriptorSet write{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
    write.dstSet = sets_[setIndex][frame];
    write.dstBinding = 0;
    write.descriptorCount = 1;
    write.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    write.pImageInfo = &info;
    vkUpdateDescriptorSets(device_, 1, &write, 0, nullptr);

    VkRenderPassBeginInfo begin{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
    begin.renderPass = pass_;
    begin.framebuffer = fb;
    begin.renderArea.extent = extent;
    vkCmdBeginRenderPass(cmd, &begin, VK_SUBPASS_CONTENTS_INLINE);
    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipe_);
    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, layout_, 0, 1,
                            &sets_[setIndex][frame],
                            0, nullptr);
    VkViewport viewport{0, 0, (float)extent.width, (float)extent.height, 0, 1};
    vkCmdSetViewport(cmd, 0, 1, &viewport);
    VkRect2D scissor{{0, 0}, extent};
    vkCmdSetScissor(cmd, 0, 1, &scissor);
    int32_t push[3] = {turn, flipY ? 1 : 0, blend ? 1 : 0};
    vkCmdPushConstants(cmd, layout_, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT,
                       0, sizeof(push), push);
    vkCmdDraw(cmd, 3, 1, 0, 0);
    vkCmdEndRenderPass(cmd);
}

bool VkUi::recordUi(VkCommandBuffer cmd, uint32_t frame, VkFramebuffer fb, VkExtent2D extent,
                    VkFormat format) {
    Display::UiLayer& layer = Display::uiLayer();
    if (!layer.configured() || !layer.visible()) return false;
    if (!ensurePipeline(format) || !ensureImage(layer.width(), layer.height())) return false;
    if (!stagingMap_[frame]) return false; // before take(): do not eat the dirty mask
    int slot = -1;
    std::vector<uint64_t> dirty;
    if (!layer.take(slot, dirty)) return false;
    struct Release {
        Display::UiLayer& l; int slot;
        ~Release() { l.release(slot); }
    } rel{layer, slot};

    const int lw = layer.width(), lh = layer.height();
    const bool fullUpload = !imageReady_;
    // Copy the dirty bands through this frame's staging buffer (the whole
    // layer is staged; the copy regions are what is saved).
    std::vector<VkBufferImageCopy> regions;
    const int tilesX = layer.tilesX(), tilesY = layer.tilesY();
    for (int ty = 0; ty < tilesY; ty++) {
        int tx = 0;
        while (tx < tilesX) {
            auto isDirty = [&](int x) {
                if (fullUpload) return true;
                int t = ty * tilesX + x;
                return t / 64 < (int)dirty.size() && ((dirty[t / 64] >> (t % 64)) & 1ull);
            };
            if (!isDirty(tx)) { tx++; continue; }
            int runEnd = tx;
            while (runEnd + 1 < tilesX && isDirty(runEnd + 1)) runEnd++;
            const int x0 = tx * Display::UiLayer::kTile;
            const int y0 = ty * Display::UiLayer::kTile;
            VkBufferImageCopy region{};
            region.bufferOffset = ((size_t)y0 * lw + x0) * 4;
            region.bufferRowLength = (uint32_t)lw;
            region.bufferImageHeight = (uint32_t)lh;
            region.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
            region.imageOffset = {x0, y0, 0};
            region.imageExtent = {(uint32_t)(std::min(lw, (runEnd + 1) * Display::UiLayer::kTile) - x0),
                                  (uint32_t)(std::min(lh, (ty + 1) * Display::UiLayer::kTile) - y0), 1};
            regions.push_back(region);
            tx = runEnd + 1;
        }
    }
    if (!regions.empty()) {
        const uint8_t* pixels = layer.buffer(slot);
        if (!pixels || !stagingMap_[frame]) return false;
        std::memcpy(stagingMap_[frame], pixels, (size_t)lw * lh * 4);
        barrier(vkCmdPipelineBarrier, cmd, image_.image,
                imageReady_ ? VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL : VK_IMAGE_LAYOUT_UNDEFINED,
                VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                imageReady_ ? VK_ACCESS_SHADER_READ_BIT : 0, VK_ACCESS_TRANSFER_WRITE_BIT,
                imageReady_ ? VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT : VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                VK_PIPELINE_STAGE_TRANSFER_BIT);
        vkCmdCopyBufferToImage(cmd, staging_[frame], image_.image,
                               VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, (uint32_t)regions.size(),
                               regions.data());
        barrier(vkCmdPipelineBarrier, cmd, image_.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_ACCESS_TRANSFER_WRITE_BIT,
                VK_ACCESS_SHADER_READ_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT);
        imageReady_ = true;
    }
    if (!imageReady_) return false;
    // 1:1 at the logical size is NEAREST; a half-size tier layer is LINEAR.
    const bool linear = lw != (int)extent.width || lh != (int)extent.height;
    // The layer's first row is the top, and so is Vulkan's: nothing to flip (GL's is the bottom).
    draw(cmd, frame, 0, fb, extent, image_.view, linear, 0, false, true);
    return true;
}

bool VkUi::recordTurn(VkCommandBuffer cmd, uint32_t frame, VkFramebuffer fb, VkExtent2D extent,
                      VkFormat format, VkImageView srcView, int rotation) {
    if (!ensurePipeline(format) || !srcView) return false;
    // The shader turns as GL sees it, y upwards; with Vulkan's y downwards the same turn goes the other way.
    draw(cmd, frame, 1, fb, extent, srcView, false, (360 - rotation) % 360, false, false);
    return true;
}

void VkUi::destroy() {
    if (!device_) return;
    freeImage(image_);
    imageW_ = imageH_ = 0;
    imageReady_ = false;
    for (uint32_t i = 0; i < kFrames; i++) {
        if (stagingMap_[i]) { vkUnmapMemory(device_, stagingMem_[i]); stagingMap_[i] = nullptr; }
        if (staging_[i]) { vkDestroyBuffer(device_, staging_[i], nullptr); staging_[i] = VK_NULL_HANDLE; }
        if (stagingMem_[i]) { vkFreeMemory(device_, stagingMem_[i], nullptr); stagingMem_[i] = VK_NULL_HANDLE; }
    }
    stagingSize_ = 0;
    if (pipe_) { vkDestroyPipeline(device_, pipe_, nullptr); pipe_ = VK_NULL_HANDLE; }
    if (pass_) { vkDestroyRenderPass(device_, pass_, nullptr); pass_ = VK_NULL_HANDLE; }
    if (vert_) { vkDestroyShaderModule(device_, vert_, nullptr); vert_ = VK_NULL_HANDLE; }
    if (frag_) { vkDestroyShaderModule(device_, frag_, nullptr); frag_ = VK_NULL_HANDLE; }
    if (pool_) { vkDestroyDescriptorPool(device_, pool_, nullptr); pool_ = VK_NULL_HANDLE; }
    if (layout_) { vkDestroyPipelineLayout(device_, layout_, nullptr); layout_ = VK_NULL_HANDLE; }
    if (setLayout_) { vkDestroyDescriptorSetLayout(device_, setLayout_, nullptr); setLayout_ = VK_NULL_HANDLE; }
    if (samplerNear_) { vkDestroySampler(device_, samplerNear_, nullptr); samplerNear_ = VK_NULL_HANDLE; }
    if (samplerLinear_) { vkDestroySampler(device_, samplerLinear_, nullptr); samplerLinear_ = VK_NULL_HANDLE; }
    format_ = VK_FORMAT_UNDEFINED;
    device_ = VK_NULL_HANDLE;
}
