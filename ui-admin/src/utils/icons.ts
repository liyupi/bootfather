import type { Component } from 'vue';
import {
  Activity,
  BarChart3,
  Bell,
  BookMarked,
  BookOpen,
  Bot,
  Briefcase,
  Building,
  Building2,
  CheckSquare,
  Clock,
  Code2,
  Cpu,
  CreditCard,
  Database,
  FileClock,
  FileCode2,
  FolderOpen,
  FolderTree,
  FormInput,
  GitBranch,
  KeyRound,
  Layers,
  LayoutDashboard,
  Lock,
  Menu,
  MessageSquare,
  Plug,
  Radio,
  Settings,
  Share2,
  Shield,
  ShieldAlert,
  ShieldCheck,
  Sliders,
  SlidersHorizontal,
  Sparkles,
  Terminal,
  Users,
  Wrench,
} from '@lucide/vue';

/**
 * 动态菜单图标注册表。
 *
 * 后端权限树仅存储轻量字符串图标名，前端在此做受控白名单映射，
 * 既避免全量打包所有图标，也防止非法组件名注入。
 */
const ICON_REGISTRY: Record<string, Component> = {
  layoutdashboard: LayoutDashboard,
  dashboard: LayoutDashboard,
  overview: LayoutDashboard,
  users: Users,
  user: Users,
  shield: Shield,
  shieldcheck: ShieldCheck,
  role: Shield,
  roles: Shield,
  keyround: KeyRound,
  menu: Menu,
  menus: Menu,
  permissions: KeyRound,
  permission: KeyRound,
  building2: Building2,
  building: Building,
  tenant: Building,
  tenants: Building,
  department: Building2,
  departments: Building2,
  briefcase: Briefcase,
  position: Briefcase,
  positions: Briefcase,
  fileclock: FileClock,
  audit: FileClock,
  audits: FileClock,
  activity: Activity,
  settings: Settings,
  system: Settings,
  sliders: Sliders,
  infra: Sliders,
  bookopen: BookOpen,
  dict: BookOpen,
  dicts: BookOpen,
  slidershorizontal: SlidersHorizontal,
  param: SlidersHorizontal,
  params: SlidersHorizontal,
  folderopen: FolderOpen,
  file: FolderOpen,
  files: FolderOpen,
  bell: Bell,
  notice: Bell,
  notices: Bell,
  clock: Clock,
  job: Clock,
  jobs: Clock,
  foldertree: FolderTree,
  gitbranch: GitBranch,
  workflow: GitBranch,
  workflows: GitBranch,
  aiworkflows: GitBranch,
  agentworkflow: GitBranch,
  graph: GitBranch,
  wrench: Wrench,
  mcp: Wrench,
  aimcp: Wrench,
  mcptools: Wrench,
  tools: Wrench,
  layers: Layers,
  lock: Lock,
  radio: Radio,
  database: Database,
  sparkles: Sparkles,
  terminal: Terminal,
  bot: Bot,
  ai: Bot,
  messagesquare: MessageSquare,
  chat: MessageSquare,
  aichat: MessageSquare,
  cpu: Cpu,
  model: Cpu,
  models: Cpu,
  aimodels: Cpu,
  shieldalert: ShieldAlert,
  governance: ShieldAlert,
  aigovernance: ShieldAlert,
  bookmarked: BookMarked,
  rag: BookMarked,
  airag: BookMarked,
  knowledgebase: BookMarked,
  kb: BookMarked,
  code2: Code2,
  code: Code2,
  lowcode: Code2,
  codegen: FileCode2,
  generator: FileCode2,
  filecode2: FileCode2,
  filecode: FileCode2,
  blueprint: FileCode2,
  blueprints: FileCode2,
  forminput: FormInput,
  form: FormInput,
  forms: FormInput,
  dynamicform: FormInput,
  dynamicforms: FormInput,
  lowcodeforms: FormInput,
  plug: Plug,
  plugin: Plug,
  plugins: Plug,
  aibridge: Plug,
  bridge: Plug,
  barchart3: BarChart3,
  barchart: BarChart3,
  chatbi: BarChart3,
  bi: BarChart3,
  analytics: BarChart3,
  creditcard: CreditCard,
  pay: CreditCard,
  payment: CreditCard,
  billing: CreditCard,
  share2: Share2,
  social: Share2,
  sso: Share2,
  socialsso: Share2,
  checksquare: CheckSquare,
  approval: CheckSquare,
  approvals: CheckSquare,
  hitl: CheckSquare,
};

export const MENU_ICON_OPTIONS = [
  'Bot',
  'MessageSquare',
  'Cpu',
  'BookMarked',
  'Wrench',
  'GitBranch',
  'ShieldAlert',
  'Code2',
  'FormInput',
  'FileCode2',
  'Plug',
  'BarChart3',
  'CreditCard',
  'Share2',
  'CheckSquare',
  'Settings',
  'Sliders',
  'Building',
  'Users',
  'Shield',
  'KeyRound',
  'Building2',
  'Briefcase',
  'FileClock',
  'BookOpen',
  'SlidersHorizontal',
  'FolderOpen',
  'Bell',
  'Clock',
  'LayoutDashboard',
  'FolderTree',
  'Activity',
  'ShieldCheck',
  'Lock',
  'Layers',
  'Database',
  'Sparkles',
] as const;

/**
 * 根据后端图标名或路由路径解析对应的 Lucide 图标组件。
 */
export function resolveMenuIcon(iconName?: string | null, routePath?: string | null): Component {
  if (iconName) {
    const normalized = iconName.toLowerCase().replace(/[-_\s]/g, '');
    if (ICON_REGISTRY[normalized]) {
      return ICON_REGISTRY[normalized];
    }
  }
  if (routePath) {
    if (routePath.includes('/plugins/ai-bridge')) return Plug;
    if (routePath.includes('/plugins/chatbi')) return BarChart3;
    if (routePath.includes('/plugins/pay')) return CreditCard;
    if (routePath.includes('/plugins/social')) return Share2;
    if (routePath.includes('/plugins/workflow')) return CheckSquare;
    if (routePath.startsWith('/plugins')) return Plug;
    if (routePath.includes('/lowcode/forms')) return FormInput;
    if (routePath.includes('/lowcode/codegen')) return FileCode2;
    if (routePath.startsWith('/lowcode')) return Code2;
    if (routePath.includes('/ai/chat')) return MessageSquare;
    if (routePath.includes('/ai/models')) return Cpu;
    if (routePath.includes('/ai/rag')) return BookMarked;
    if (routePath.includes('/ai/mcp')) return Wrench;
    if (routePath.includes('/ai/workflows')) return GitBranch;
    if (routePath.includes('/ai/governance')) return ShieldAlert;
    if (routePath.startsWith('/ai')) return Bot;
    if (routePath.includes('tenant')) return Building;
    if (routePath.includes('dict')) return BookOpen;
    if (routePath.includes('param')) return SlidersHorizontal;
    if (routePath.includes('file')) return FolderOpen;
    if (routePath.includes('notice')) return Bell;
    if (routePath.includes('job')) return Clock;
    if (routePath.includes('infra')) return Sliders;
    if (routePath.includes('user')) return Users;
    if (routePath.includes('role')) return Shield;
    if (routePath.includes('menu') || routePath.includes('permission')) return KeyRound;
    if (routePath.includes('dept') || routePath.includes('department')) return Building2;
    if (routePath.includes('position')) return Briefcase;
    if (routePath.includes('audit') || routePath.includes('log')) return FileClock;
  }
  return Layers;
}
